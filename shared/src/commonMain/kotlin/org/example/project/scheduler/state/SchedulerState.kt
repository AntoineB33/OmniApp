package org.example.project.scheduler.state

import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.PeriodKindStyle
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellList
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.ForcedTaskStart
import org.example.project.scheduler.model.ForcedTaskSwitch
import org.example.project.scheduler.model.PriorityWeightPin
import org.example.project.scheduler.model.RelativePriorityPinKey
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskRelationKey
import org.example.project.scheduler.model.TaskRelationMark
import org.example.project.scheduler.model.TaskTreeId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.persistence.EncodedDelta
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.platform.ShortcutBinding
import org.example.project.scheduler.platform.VoiceCue
import org.example.project.scheduler.platform.VoiceUtterance

data class SchedulerSelection(
    val main: CellId? = null,
    val selected: Set<CellId> = emptySet(),
    /** Fixed end of a Shift+Click / Shift+Arrow range; `null` for disjoint Ctrl multi-select. */
    val rangeAnchor: CellId? = null,
    /**
     * Expanded occurrence that owns the current selection path for mirrored subtrees.
     * `null` for cells rendered in the root viewport list.
     */
    val renderVia: CellId? = null,
)

/**
 * `docs/scheduler_score.md` § *The score*: **the balance of the two optimization criteria**, `w` in `J = J_1 + w·J_2`
 * — how much a task panel cut short of its minimum execution time (criterion 2) weighs against the priority
 * percentages being followed over the smallest window (criterion 1). 1 is the balance the definition derives (both
 * criteria in one unit); 0 follows the percentages alone, cutting panels as short as that takes; a larger value holds
 * panels at their minimum and lets the percentages lag further behind.
 */
const val DEFAULT_MINIMUM_TIME_WEIGHT: Double = 1.0
const val MIN_MINIMUM_TIME_WEIGHT: Double = 0.0
const val MAX_MINIMUM_TIME_WEIGHT: Double = 100.0

/** A balance kept in its bounds; a value that is not a number is the default. */
fun minimumTimeWeightOf(value: Double): Double =
    if (value.isNaN()) DEFAULT_MINIMUM_TIME_WEIGHT else value.coerceIn(MIN_MINIMUM_TIME_WEIGHT, MAX_MINIMUM_TIME_WEIGHT)

/**
 * **What the line of an earlier build crossed at a screen of ONE period the user stated**: that build took it off the
 * period, and what it took stays off ([SchedulerDomain.statedPanels]). The line crosses no period any more: what the
 * user's modes and actions ask at the chip is read beside it (`docs/invariants/screen-breaks.md`).
 *
 * [sinceMillis] is when the user last stated the period (drew it, moved it, resized it): a crossing before that is
 * about a period that was not there, so stating a period over the past — rewriting history, which the requirements
 * allow — is never undone by a stretch the line had walked before.
 */
data class PeriodCrossing(
    val sinceMillis: Long = Long.MIN_VALUE,
    val ranges: List<org.example.project.scheduler.model.TaskTimeRange> = emptyList(),
)

/**
 * `docs/scheduler/scheduler requirements.md`: **the "allocated resources quantity" hyperparameter `q` in [0, 1]** until the user
 * sets another — a quarter of what the pace allows, given back once the search has gone `q²` of it without a gain
 * (`SearchBudget.paced`): a run to `now + 168 h` on a 12-task tree is about a minute and a half (2026-11-21; it was half an
 * hour when every step spent its whole grant).
 */
const val DEFAULT_PLAN_RESOURCES: Double = 0.25

/**
 * `docs/scheduler_score.md` § *Automatic q* (user rule 2026-11-30: *"q can be different for each device, and is by default
 * automatically adjusted with the device's resources"*): **the `q` this device uses while its user has set none**
 * ([SchedulerState.planResources] null). [auto] is set once by the engine from what the device offers ([of]); before that,
 * and in a test, it is [DEFAULT_PLAN_RESOURCES].
 */
object DevicePlanResources {
    @kotlin.concurrent.Volatile
    var auto: Double = DEFAULT_PLAN_RESOURCES

    /**
     * The automatic `q` of a device with [cores] processors: `0.25·√(cores/4)` within [[MIN_AUTO], [MAX_AUTO]] — the
     * search is one thread, so the more cores, the smaller the share of the machine a step takes — halved on a phone,
     * whose battery pays for it; to the hundredth. 4 cores: 0.25 (the old fixed default); 8 or more: 0.35; a phone of 8: 0.18.
     */
    fun of(cores: Int, phone: Boolean): Double {
        val base = (0.25 * kotlin.math.sqrt(cores.coerceAtLeast(1) / 4.0)).coerceIn(MIN_AUTO, MAX_AUTO)
        val q = if (phone) (base / 2).coerceAtLeast(MIN_AUTO) else base
        // To the hundredth, so the settings field shows a number one can read.
        return kotlin.math.round(q * 100) / 100
    }

    const val MIN_AUTO: Double = 0.1
    const val MAX_AUTO: Double = 0.35
}

data class SchedulerHistory(
    val pointer: Int = -1,
    val units: List<HistoryUnit> = emptyList(),
)

/**
 * PRD §5 History Architecture: history is split into independent categories, each with its own list
 * of units and pointer — changes made in Edit Mode, selection-state changes, calendar edits, and
 * "the rest" (tree/expansion mutations), and the moves of the focus between windows. Which chord walks
 * which is [chords].
 *
 * Ctrl+Z/Y target [Edit] while an Edit-Mode session is open (so it only touches that session's text
 * changes), and otherwise the units of [Main] and [Calendar] **made in the focused window** — the unit's
 * window, not its category, is what "relative to the focused window" reads (`SchedulerReducer.undoIn`).
 */
enum class HistoryCategory {
    Edit, Selection, Calendar, Main, WindowNav,

    /**
     * User rule 2026-11-21 (*"make them isolated lists. Two pins can't share history units"*): **the keystrokes of the
     * Search bars** ([ExternalKeys.SEARCH_TEXT]) — a list of their own, each bar's units walked by that bar's ↑ / ↓ alone
     * (`SchedulerReducer.searchTextStep`), never by Ctrl+Z or Ctrl+Shift+Z. Local to the device ([Delta.localOnly]).
     */
    SearchText,
}

/**
 * PRD §5/§6: the three history chords, as the History window's third filter dimension — "show me only what
 * `Ctrl+Z` walks", "only what `Alt+←`/`Alt+→` walks", "only what `Shift+Alt+←`/`Shift+Alt+→` walks".
 *
 * Each is relative to where the user is (`SchedulerReducer.undoIn` / `undoPosition`): the first walks the
 * **changes** made in the focused window, the second the **selections** of the focused window, and the third
 * **every position** — every selection of every window and every move of the focus between windows.
 */
enum class HistoryChord(val label: String) {
    /** The changes: of the focused window by `Ctrl+Z` / `Ctrl+Y`, of every window by `Ctrl+Shift+Z` / `Ctrl+Shift+Y`. */
    Undo("Ctrl+Z"),

    /** The selections of the focused window: `Alt+←` / `Alt+→`. */
    Selection("Alt+arrows"),

    /** Every selection and every focus move, whatever the window: `Shift+Alt+←` / `Shift+Alt+→`. */
    Position("Shift+Alt+arrows"),
}

/**
 * PRD §5/§6: **which chords walk this category's units** — the one statement of that mapping, which the
 * History window's chord filter reads and `SchedulerReducer`'s undo routing must stay inside.
 * `HistoryChordFilterTest` pins it.
 */
val HistoryCategory.chords: Set<HistoryChord>
    get() = when (this) {
        HistoryCategory.Edit, HistoryCategory.Calendar, HistoryCategory.Main -> setOf(HistoryChord.Undo)
        HistoryCategory.Selection -> setOf(HistoryChord.Selection, HistoryChord.Position)
        HistoryCategory.WindowNav -> setOf(HistoryChord.Position)
        // Walked by the arrows of its own bar, which is no chord.
        HistoryCategory.SearchText -> emptySet()
    }

/**
 * PRD §6/§7: **the windows of the app** — where a History Unit was made (the History window's first filter
 * dimension) AND the window the user is focused on ([SchedulerState.focusedWindow]). They are one list since
 * every window claims the focus (user rule, 2026-09-25): the history chords are relative to the focused window,
 * so a window that could not be focused would have no `Ctrl+Z` of its own. It used to be two enums — five
 * focus targets beside this list — and every window outside the five filed its focus under the tree.
 *
 * Persisted by NAME (the focused window, each unit's window, each focus move): a name this build does not know
 * decodes to the tree (focus) or to no window (a unit), and an entry must never be renamed.
 *
 * The debug time-simulation panel is not here: it is not a window of the app, and it commits nothing.
 */
enum class HistoryWindow(val label: String) {
    Tree("Task tree"),
    Calendar("Calendar"),
    History("History"),
    Sleep("Sleep"),
    Alarms("Alarms & timers"),
    TaskTrees("Task trees"),
    TaskRelations("Task relations"),
    Categories("Categories"),
    DefaultSubtree("Default sub-tree"),
    Shortcuts("Shortcuts"),
    Search("Search"),
    ConfigSearch("Search configurations"),
    Online("Online"),
    AddedConfig("Added elements configurations"),

    // Every other window type (user rule 2026-10-01: "made in" lists ALL the types of window). A press in one of
    // them moves the focus to it like a press in any window (`WindowFrameHost.onFocus` → `FocusWindow`), so what is
    // done there is stamped with it rather than with the window it was opened from.
    TaskEdit("Task (default sub-tree)"),
    CategoryEdit("Category (default sub-tree)"),
    PriorityWeights("Priority weights"),
    RelativePriority("Relative priority"),
    DeepCopy("Deep copy"),
    AlarmDefaults("Default alarm or timer"),
    ReminderDefaults("Default reminder"),
    CalendarElements("Calendar elements"),
    CalendarEntry("Calendar block"),
    CalendarPeriod("Calendar period"),
    CalendarReminder("Calendar reminder"),
    ReminderConstraint("Constrained in"),
    HistoryEntryInfo("History entry"),
    TaskTreeDetail("Task tree details"),
    Notice("Notice"),

    /**
     * The left-side menu, which is no window and never holds the focus. What is done there is stamped so
     * ([SchedulerIntent.MadeIn]) and undone from WHICHEVER window has the focus (user rule 2026-11-01).
     */
    Menu("Left-side menu"),
}

/**
 * One undone or redone change to something `App` keeps ([SchedulerState.externalRestores]): [key] names it
 * (`search/<frame id>`, `window/<frame id>`, `menu`), [to] is what it goes back to — three-way: only while it is still
 * [from]; another change made since is left alone.
 */
data class ExternalRestore(val seq: Long, val key: String, val from: String?, val to: String?)

/** How many restores [SchedulerState.externalRestores] keeps: `App` reads them within a frame of being queued. */
const val MAX_EXTERNAL_RESTORES: Int = 32

/** [this] with a restore of [key] from [from] to [to] queued for `App`. */
/** The `q` in force on this device: the one its user set ([SchedulerState.planResources]), else the automatic one. */
fun SchedulerState.planQ(): Double = planResources ?: DevicePlanResources.auto

fun SchedulerState.withExternalRestore(key: String, from: String?, to: String?): SchedulerState {
    val seq = (externalRestores.lastOrNull()?.seq ?: 0L) + 1
    return copy(externalRestores = (externalRestores + ExternalRestore(seq, key, from, to)).takeLast(MAX_EXTERNAL_RESTORES))
}

/**
 * **The titles the app's notifications are posted under** — one per thing that can speak up. Stated here, once, because
 * a title is read twice: the engine posts under it, and [NotificationSource.of] tells from it what a logged
 * notification came from.
 */
object NotificationTitles {
    /** PRD §11: the scheduler's own — the task the plan says to do now. */
    const val TASK_TO_DO_NOW: String = "Task to do now"

    /** PRD §15: a screen break starting, and the end of one. */
    const val SCREEN_BREAK: String = "Eye break"
    const val SCREEN_BREAK_OVER: String = "Eye break over"

    /** The guided blinks of a break were heard to their end ([org.example.project.scheduler.domain.BlinkSet]): no break starting. */
    const val BLINKS_DONE: String = "Blinks done"

    /** A set of guided blinks at the start of a rest that is no break. */
    const val BLINKS: String = "15 squeeze-blinks"

    /** The same until 2026-12-27: what the log holds from before. */
    val FORMER_SCREEN_BREAKS: Set<String> = setOf("Screen break", "Screen break over")

    /** PRD §17: the wind-down, an hour before bedtime. */
    const val STOP_WORK: String = "Stop work"

    /** PRD §18 / §14: a ring, titled by what rang. */
    const val ALARM: String = "Alarm"
    const val TIMER: String = "Timer"
    const val REMINDER: String = "Reminder"

    /** PRD §7 / §11: a system-wide chord's receipt, and the chord turning the notifications back on. */
    const val SHORTCUT_RECEIVED: String = "Shortcut received"
    const val NOTIFICATIONS_ON: String = "Notifications on"
}

/**
 * **What a notification came from** (anomaly 2026-10-05: the Search window could not tell them apart): read off the
 * title it was posted under ([of]), so the notifications logged before this existed have a source too.
 *
 * The scheduler engine is not one of them: it posts no notification of its own. What IT produces — each set of rules
 * it found — is listed with the History Units (user rule 2026-10-06, `SearchDomain.Filters.historyEngine`).
 */
enum class NotificationSource(val label: String) {
    /** PRD §11: the notification naming the task the plan says to do now. */
    TaskToDoNow("task to do now"),
    ScreenBreak("eye break"),
    SleepSchedule("sleep schedule"),
    Alarm("alarm"),
    Timer("timer"),
    Reminder("reminder"),
    Shortcut("keyboard shortcut"),

    /** A title no source claims — one an older build posted under. */
    Other("other");

    companion object {
        fun of(title: String): NotificationSource =
            when (title) {
                NotificationTitles.TASK_TO_DO_NOW -> TaskToDoNow
                NotificationTitles.SCREEN_BREAK, NotificationTitles.SCREEN_BREAK_OVER, NotificationTitles.BLINKS_DONE, NotificationTitles.BLINKS -> ScreenBreak
                NotificationTitles.STOP_WORK -> SleepSchedule
                NotificationTitles.ALARM -> Alarm
                NotificationTitles.TIMER -> Timer
                NotificationTitles.REMINDER -> Reminder
                NotificationTitles.SHORTCUT_RECEIVED, NotificationTitles.NOTIFICATIONS_ON -> Shortcut
                in NotificationTitles.FORMER_SCREEN_BREAKS -> ScreenBreak
                else -> Other
            }
    }
}

/**
 * PRD §6: the History window's **other** origin dimension — the rows the app itself produced rather than
 * the user, in a window. The two dimensions partition the list: a row either came out of a window (it is a
 * History Unit and carries a [HistoryWindow]) or out of one of these (it is not a History Unit at all —
 * nothing undoes it and it carries no delta).
 *
 * [SchedulerEngine] is the scheduler's own record of each re-plan, including the **set of rules** it ran
 * ([SchedulerRunEntry]); [Notification] is the notification log (PRD §7); [Api] is the Supabase-usage log
 * (the free-plan draw-down). All three are local-only, per-device diagnostics.
 */
enum class HistorySource(val label: String) {
    SchedulerEngine("Scheduler engine"),
    Notification("Notifications"),
    Api("Supabase API"),
}

/**
 * PRD §5/§6: every History Unit lives in one shared timeline; the categories are just how the History
 * Manager *queries and groups* that timeline into columns. [WindowNav] holds window-navigation units
 * (PRD §7) — recorded for display but, for now, not walked by any undo/redo command.
 */
data class SchedulerHistories(
    val edit: SchedulerHistory = SchedulerHistory(),
    val selection: SchedulerHistory = SchedulerHistory(),
    val calendar: SchedulerHistory = SchedulerHistory(),
    val main: SchedulerHistory = SchedulerHistory(),
    val windowNav: SchedulerHistory = SchedulerHistory(),
    /** The Search bars' keystrokes ([HistoryCategory.SearchText]). */
    val searchText: SchedulerHistory = SchedulerHistory(),
) {
    fun forCategory(category: HistoryCategory): SchedulerHistory =
        when (category) {
            HistoryCategory.Edit -> edit
            HistoryCategory.Selection -> selection
            HistoryCategory.Calendar -> calendar
            HistoryCategory.Main -> main
            HistoryCategory.WindowNav -> windowNav
            HistoryCategory.SearchText -> searchText
        }

    fun withCategory(category: HistoryCategory, history: SchedulerHistory): SchedulerHistories =
        when (category) {
            HistoryCategory.Edit -> copy(edit = history)
            HistoryCategory.Selection -> copy(selection = history)
            HistoryCategory.Calendar -> copy(calendar = history)
            HistoryCategory.Main -> copy(main = history)
            HistoryCategory.WindowNav -> copy(windowNav = history)
            HistoryCategory.SearchText -> copy(searchText = history)
        }

    /**
     * Healed on load (2026-11-21): the Search bars' keystrokes written into [main] before they had a list of their own
     * ([HistoryCategory.SearchText]) moved there, in time order — so Ctrl+Z no longer walks them, and their bar's ↑ / ↓
     * still does. [main]'s pointer stays on the unit it stood on (or the last other one before it). The same object when
     * there are none.
     */
    fun withSearchTextApart(): SchedulerHistories {
        fun isKeystroke(unit: HistoryUnit) = (unit.delta as? ExternalDelta)?.key?.startsWith(ExternalKeys.SEARCH_TEXT) == true
        if (main.units.none(::isKeystroke)) return this
        val moved = main.units.filter(::isKeystroke)
        val kept = main.units.filterNot(::isKeystroke)
        val pointer = main.units.take(main.pointer + 1).count { !isKeystroke(it) } - 1
        val texts = (searchText.units + moved).sortedWith(compareBy({ it.timeMillis }, { it.chronoId }, { it.deviceId }, { it.deviceSeq }))
        return copy(
            main = SchedulerHistory(pointer = pointer, units = kept),
            searchText = SchedulerHistory(pointer = texts.indexOfLast { !it.undone }, units = texts),
        )
    }

    /** Every category's history, in a fixed order — for queries that span the whole timeline. */
    fun all(): List<Pair<HistoryCategory, SchedulerHistory>> =
        HistoryCategory.entries.map { it to forCategory(it) }

    /**
     * Whether any retained unit (in any category) was committed under the diverged debug clock and so
     * is pending revert at the next app start. Drives the debug panel's red "will be reverted" warning.
     */
    val hasPendingDebugRollback: Boolean
        get() = all().any { (_, history) -> history.units.any { it.debugTainted } }
}

/**
 * PRD §6: one recorded change. [timeMillis] is the exact wall-clock instant (epoch millis) of the
 * change. [chronoId] only breaks ties between units that share the same [timeMillis]: it is **0** by
 * default and becomes 1, 2, … (in commit order) when an earlier retained unit already carries the
 * same timestamp, so truly simultaneous events still sort deterministically.
 *
 * [debugTainted] marks a unit committed while the debug time-simulation clock was diverged from the
 * real wall clock (accelerated / paused / leaped). Such units are persisted like any other, but the
 * next app start reverts and deletes them (see `TaskSchedulerViewModel.loadInitialState`) so debug
 * fast-forwarding never pollutes the real saved data with future-dated changes.
 */
/** Names one of this device's units: its category, and its number there ([HistoryUnit.deviceSeq]). */
data class HistoryUnitId(val category: HistoryCategory, val deviceSeq: Long)

data class HistoryUnit(
    val timeMillis: Long,
    val chronoId: Long = 0,
    val delta: Delta,
    val debugTainted: Boolean = false,
    /**
     * PRD §6: the window of the app the change was made in — what the History window's window drop-down
     * filters on. Stamped once, at commit, from `SchedulerReducer.activeWindow`; `null` means the shell
     * named no window (a headless host, a test, or a unit written by a build older than this field).
     *
     * A merged gesture (see [Delta.coalesceKey]) keeps the window the FIRST keystroke was made in, which is
     * the same side of the gesture its timestamp and its `before` state come from.
     */
    val window: HistoryWindow? = null,
    /**
     * User rule 2026-11-12: **which copy** of [window] the change was made in — `""` for the original (and for every
     * unit written before copies were told apart), `"#2"` for its second copy: what [SchedulerState.focusedInstance]
     * held. A window's Ctrl+Z walks its own copy's changes, never another copy's. Stored with [window] as one text, the
     * copy's frame id ([windowColumn]).
     */
    val instance: String = "",
    /**
     * `docs/invariants/persistence.md` § *One history, per-device undo*: the device that made the change. Every
     * device of the account holds the same history, and Ctrl+Z / Ctrl+Y / Alt+arrows only ever walk the units of
     * the device they are pressed on. `""` is a unit written before units had an owner; the device that loads it
     * claims it ([SchedulerReducer.claimUnownedUnits]).
     */
    val deviceId: String = "",
    /** This unit's number among its device's units of the category — its identity across devices. */
    val deviceSeq: Long = 0,
    /** True when its device has undone it (it is still redoable there). */
    val undone: Boolean = false,
    /**
     * User rule 2026-11-22: **the pin that undid it** (`SchedulerReducer.Pin.id`) — a window's `Ctrl+Z`, `Ctrl+Shift+Z`,
     * a window's `Alt+←`, `Shift+Alt+←`, `Ctrl+Page Up`, a Search bar's ↑. Only that pin redoes it; every other pin
     * walking the same list passes over it. Null while applied — and on a unit undone before pins were recorded, read as
     * `SchedulerReducer.legacyPinOf`. Carried in the unit's row text, like [undone].
     */
    val undoneBy: String? = null,
    /**
     * The last instant this device changed the unit — committed it, merged a keystroke into it, undid or redid it.
     * A sync pushes the units changed since its last push; `0` is a unit nothing has touched since it was loaded.
     */
    val changedAtMillis: Long = 0,
) {
    /** Whether [device] may undo or redo this unit. */
    fun ownedBy(device: String): Boolean = deviceId == device || deviceId.isEmpty()
    /**
     * The serialized form of [delta] plus its digest, computed at most ONCE per unit
     * (`SchedulerStateCodec.encodedDeltaOf`, which is the only reader and the only writer).
     *
     * A unit is immutable once committed, so its JSON is too — and the reducer carries the same unit OBJECT
     * by reference through every state copy it makes, so this memo survives every edit. Without it, each
     * save re-serialized every unit in the category: `encodeSnapshot` is called on the 400 ms save debounce
     * AND again for `syncFingerprint`, and on a mature account that is tens of MB of JSON per keystroke —
     * which no amount of cleverness in the store could have made cheap, because the store is handed the
     * strings already built. It is seeded on load from the row just read, so a launch re-serializes nothing.
     *
     * Deliberately a `var` outside the constructor: it is a memo of a value already determined by [delta],
     * so it takes no part in [equals]/[hashCode]/[copy] and two units that differ only here are the same
     * unit. A race between two threads computing it writes the same answer twice.
     */
    internal var encodedDelta: EncodedDelta? = null
}

/**
 * One line in the History Manager's **Notifications** column: the text of a notification the app posted,
 * with the (sim) wall-clock instant it fired at. A bounded, per-device **diagnostic** log — a **rolling tail**
 * capped at [SchedulerState.MAX_NOTIFICATION_LOG]: the app keeps the most RECENT that many notifications and
 * drops the oldest, the same shape as [SupabaseUsageEntry]. Derived / local-only: recorded
 * via the non-syncing [org.example.project.scheduler.state.SchedulerIntent.RecordNotification], stripped from
 * the sync fingerprint, and carried across a remote pull ([SchedulerState.withLocalViewStateFrom]) so a
 * peer's snapshot never overwrites it.
 *
 * [cue] is the bundled recording the notification was spoken with, when it was one of the phrases PRD §15
 * fixes word for word — the same argument `notifyUser` passed to [VoiceUtterance.forNotification]. It is kept
 * so the History window can replay **the** vocal message of the entry: `(title, message)` alone cannot tell a
 * look-away's start (spoken off the WAV) from a rest pose's (synthesized from its text), both titled "Screen
 * break". `null` = spoken from its own text, and also what every entry recorded before this field decodes to.
 */
data class NotificationLogEntry(
    val timeMillis: Long,
    val title: String,
    val message: String,
    val cue: VoiceCue? = null,
    /**
     * The notification's own spoken sentence when it had one ("I'm away", "Current task: …" — user spec
     * 2026-09-26), `""` when it said nothing; null = its text read out, and what every entry recorded before
     * this field decodes to.
     */
    val spoken: String? = null,
) {
    /** What this notification SOUNDS like — through the one funnel that decided it when it fired; null = silent. */
    val utterance: VoiceUtterance? get() = VoiceUtterance.forNotification(title, message, cue, spoken)
}

/**
 * One line in the History Manager's **Supabase usage** column: a single Supabase HTTP call the app made, with
 * the free-plan [resource] bucket it draws down, a compact [operation] label, the response [status], and the
 * best-effort request/response byte counts (egress **bandwidth** is itself a free-plan limit). A bounded,
 * per-device **diagnostic** log — a **rolling tail** capped at [SchedulerState.MAX_SUPABASE_USAGE_LOG] (the most
 * RECENT that many; unlike [NotificationLogEntry]'s first-N audit, this tracks ongoing consumption). Derived /
 * local-only: recorded via the non-syncing
 * [org.example.project.scheduler.state.SchedulerIntent.RecordSupabaseUsage], stripped from the sync fingerprint,
 * and carried across a remote pull ([SchedulerState.withLocalViewStateFrom]) so a peer's snapshot never touches it.
 */
data class SupabaseUsageEntry(
    val timeMillis: Long,
    val resource: String,
    val operation: String,
    val requestBytes: Long,
    val responseBytes: Long,
    val status: Int,
)

/**
 * PRD §6/§9: one run of the **scheduler engine** — the [HistorySource.SchedulerEngine] rows of the History
 * window. A re-plan is not a History Unit (PRD §9: a schedule is derived from the current state, so nothing
 * undoes it), but it IS the app deciding something, and the one thing about it the user cannot otherwise see
 * is *what the scheduler was asked and what it answered* — and `docs/scheduler/scheduler requirements.md` keeps those
 * two apart, so this row does too:
 *
 * - [ruleState] is the § *Rule State Definition* the fill READ: every schedulable task with the priority
 *   share, minimum time and resilience it had at [nowMillis]. That is what the **user** authored.
 * - [rules] is the set of rules the scheduler **RETURNED**: the instructions that, parameterized by the
 *   now-line and its mode, give the future ([SchedulerDomain.describeScheduleRules]).
 *
 * They were one list once, under the name of the second, and the History window then showed the question in
 * the place where it said it was showing the answer. The information window hands each of them to the
 * clipboard as its own section.
 *
 * **RAM-only, this session only** — held by `TaskSchedulerViewModel`, capped at [MAX_ENTRIES], and never
 * written to the DB or the wire. Both lists are re-derivable from the state by definition (docs/invariants/persistence.md
 * authoritative-vs-derived), and a rolling tail of them in `app_state` would put hundreds of KB of text on
 * the save path that ADR 0007 exists to keep short.
 *
 * [kind] says which of the two plan events this was (a re-plan or a horizon extension, see
 * `SchedulerReducer.reduceRefreshSchedule` / `reduceExtendSchedule`); [nowMillis] and [tpMode] are the two
 * parameters the returned rules are written against; [horizonMillis] says how far it materialized and
 * [panelCount] how many panels the state carried afterwards.
 */
data class SchedulerRunEntry(
    val timeMillis: Long,
    val kind: Kind,
    val horizonMillis: Long,
    val panelCount: Int,
    /** The § *Rule State Definition* the fill read — the scheduler's INPUT, one line per schedulable task. */
    val ruleState: List<String> = emptyList(),
    /** The set of rules the fill RETURNED — its answer, one line per instruction. */
    val rules: List<String> = emptyList(),
    /** The now-line the rules are parameterized by; the app clock's `now` at the fill, not [timeMillis]. */
    val nowMillis: Long = timeMillis,
    /** The now-line mode the rules are parameterized by (see `DynamicPeriods.MODE_*`). */
    val tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
    /**
     * `docs/scheduler_score.md` § *Degradation*: what the search past its step-bounded passes did — above all
     * whether the continuation is CERTIFIED the best over the candidate lengths. Null when nothing was searched.
     */
    val search: org.example.project.scheduler.domain.SearchReport? = null,
    /** The score of the searched continuation (`docs/scheduler_score.md`), null when nothing was searched. */
    val score: Double? = null,
) {
    /** Which of PRD §9's two plan events produced this row. */
    enum class Kind(val label: String) {
        /** A change to the scheduling rules: the plan is recomputed from the now-line. */
        Replan("Re-plan"),

        /** The horizon grew: the plan already ahead of the line is KEPT and only its tail is materialized. */
        Extension("Horizon extension"),

        /** Another device of the account planned: its rules were taken in instead of searched. */
        Adopted("Rules adopted from a peer"),

        /**
         * The now-line changed mode class: the rules' answer for the new path, the instant schedule's policy, was laid
         * from the line (user rule 2026-11-18).
         */
        ModeSwitch("Now-line mode switch"),

        /**
         * The app started and KEPT the plan it was closed with (`SchedulerDomain.planHoldsAtLaunch`): no run happens
         * then, so without this row the session's list is empty until the plan is next extended or re-made — and the
         * set of rules in force, found before the restart, is listed nowhere (anomaly 2026-10-06). Dated when the plan
         * was made.
         */
        KeptAtLaunch("Plan in force at launch"),
    }

    companion object {
        /**
         * How many runs the RAM-only log keeps (a rolling tail — the most recent that many). Small on
         * purpose: each row carries one line per schedulable task, so this is the only thing bounding it.
         */
        const val MAX_ENTRIES = 50
    }
}

sealed interface Delta {
    /** PRD §5/§6 History Manager: a short human-readable name for this unit (shown in the history window). */
    val label: String

    /**
     * PRD §5/§6 History Manager: the human-readable specifics of this unit — one line per concrete change
     * (a renamed cell, an added/removed panel, the selection before→after, …). Derived from the unit's
     * own before/after data so the window can display all of a unit's data, not just its [label]. Empty
     * when the unit carries no meaningful per-item detail.
     */
    val details: List<String> get() = emptyList()

    /**
     * PRD §5/§6: the **field-focus session** this unit belongs to, or `null` (the default) for a unit that
     * stands alone.
     *
     * A window whose fields are edited *live* — the Alarms window pushes its whole list on every keystroke —
     * would otherwise commit one History Unit per character, and Ctrl+Z would walk a five-letter label back
     * five times. Two consecutive units of the same category carrying the same non-null key are the SAME
     * gesture (one field, one focus session) and are merged into one unit by `commitDelta`; a structural
     * change (add / remove / a switch) carries `null` and so can never be absorbed into a text edit.
     *
     * Deliberately **not persisted**: a unit reloaded from the DB has closed its gesture, so nothing may
     * merge into it and a key minted in a later session can never collide with it.
     */
    val coalesceKey: String? get() = null

    /**
     * Whether the APP authored this change, not the user (the work the line banks as it advances). Such a unit stays
     * in the history, to be seen and for the debug rollback, but no chord walks it and it discards no redo:
     * `docs/invariants/persistence.md` § *One history, per-device undo*.
     */
    val authoredByApp: Boolean get() = false

    /**
     * Whether this change touched local-only view state alone (`persistence.md` § *State: authoritative, derived,
     * local-only*). The unit is a unit like any, and rides the next push, but it is no reason for one: it is out of the
     * sync fingerprint ([SchedulerState.withLocalViewStateNeutralized]).
     */
    val localOnly: Boolean get() = false

    /**
     * Whether the unit is pushed to the account's server at all. A keystroke of a Search bar is not (user rule 2026-11-20,
     * `ExternalKeys.SEARCH_TEXT`): what a bar holds is this device's view, and a row a keystroke would be a stream no
     * other device walks — this device's own undo is the only reader. Such a unit is [localOnly] too.
     */
    val synced: Boolean get() = true

    /**
     * Merge this unit onto [previous] — the unit currently at the category's pointer — returning the single
     * unit the two together are, or `null` when they must stay two (a different delta kind, or a different
     * [coalesceKey]). Only ever asked when this unit's [coalesceKey] is non-null.
     *
     * The merged unit keeps [previous]'s *before* side, which is what makes one Ctrl+Z walk the whole
     * gesture back to what the field held when it took the focus.
     */
    fun coalesceOnto(previous: Delta): Delta? = null

    fun undo(state: SchedulerState): SchedulerState
    fun redo(state: SchedulerState): SchedulerState

    /**
     * The change applied the moment it is made. [undo] and [redo] run later, against a state other devices may have
     * changed since, so they apply three-way (`docs/invariants/persistence.md` § *One history, per-device undo*); a
     * commit applies onto the very state the change was computed from, so it sets its values exactly.
     */
    fun commit(state: SchedulerState): SchedulerState = redo(state)
}

/** These histories without the units of local-only view state ([Delta.localOnly]): the same object when there are none. */
internal fun SchedulerHistories.withoutLocalOnlyUnits(): SchedulerHistories {
    // The Search bars' keystrokes are all local ([HistoryCategory.SearchText]).
    val apart = if (searchText.units.isEmpty()) this else copy(searchText = SchedulerHistory())
    val units = apart.main.units
    if (units.none { it.delta.localOnly }) return apart
    val kept = units.filterNot { it.delta.localOnly }
    return apart.withCategory(HistoryCategory.Main, SchedulerHistory(pointer = kept.indexOfLast { !it.undone }, units = kept))
}

/** Tree + title index fields affected by structural / edit mutations. */
data class TreeSnapshot(
    val cells: Map<CellId, Cell>,
    val lists: Map<CellListId, CellList>,
    val tasks: Map<TaskId, Task>,
    val titleToTaskIds: Map<String, List<TaskId>>,
    val nextTaskCounter: Int,
    val nextCellCounter: Int,
)

/**
 * One **task tree**: a named alternative version of the whole task tree, picked in the selector above the
 * tree. The trees are *live*, not frozen backups — the selected one IS the tree the app shows and edits, and
 * switching away flushes whatever the user did into [tree] before loading the next one (see
 * [SchedulerState.withActiveTaskTreeFlushed]). So the account can hold, say, a "Work" and a "Studies"
 * arrangement of its tasks and move between them without either losing anything.
 *
 * [tree] keeps the tasks' completed-work **records** (unlike [SchedulerState.captureTree], which strips them
 * for the Undo/Redo history): a task that exists only in an inactive tree has nowhere else for its record to
 * live, so stripping here would erase it at the next switch. [expanded] rides along so a tree comes back
 * expanded the way it was left.
 *
 * While a tree is the active one its [tree] is **stale by design** — the live [SchedulerState] fields are the
 * truth for it, and the flush on the way out is what makes the stored copy current again. Nothing ever reads
 * the active entry's [tree] without flushing first.
 */
data class TaskTreeEntry(
    val id: TaskTreeId,
    val title: String,
    val tree: TreeSnapshot,
    val expanded: Set<CellId> = emptySet(),
    /**
     * The instant this tree's priorities are the account's *actual* ones — set in the "All task trees"
     * window and drawn on its timeline. `null` (the default, and what every pre-existing payload decodes
     * to) means the tree is not on the timeline at all and takes no part in the blend.
     *
     * A dated tree is a **keyframe**: between two consecutive dates the scheduler follows a continuous
     * linear interpolation of the two trees' absolute priorities, with a task missing from one side
     * counting as 0% there (see [org.example.project.scheduler.domain.SchedulerDomain.blendedTaskPriorities]).
     * Before the first date and after the last one the nearest keyframe holds unchanged.
     */
    val dateMillis: Long? = null,
)

/**
 * Everything a task-tree switch/creation/rename moves at once — the stored trees, which one is active, the
 * id counter, and the live tree + expansion the selected one projects into [SchedulerState]. Captured
 * before/after by the reducer's `TaskTreeDelta` so Ctrl+Z walks a switch back as one step.
 *
 * Undo can only reach a tree mutation *older* than a switch by undoing that switch first (history is walked
 * in order), which is what keeps a [TreeMutationDelta] recorded under one tree from ever being replayed onto
 * another.
 */
data class TaskTreeStateSnapshot(
    val trees: List<TaskTreeEntry>,
    val activeId: TaskTreeId?,
    val nextCounter: Int,
    val tree: TreeSnapshot,
    val expanded: Set<CellId>,
)

/**
 * PRD §4/§7 **Default sub-tree**: the template grafted under every task the user creates.
 *
 * It is a **real task tree**, in exactly the shape a [TaskTreeEntry] stores — its own cells, lists and tasks,
 * rooted at the same well-known ids every tree uses ([org.example.project.scheduler.model.WellKnownIds]).
 * That is the whole point: the "Default sub-tree" window renders it with the *same* component the task tree
 * is drawn by, so it has the same chrome, the same gestures, the same §13 contextual menu and the same Edit
 * Mode, with no second copy of any of it. A template row is therefore a real [Task] — which is what lets the
 * menu's "edit task" write a screen switch, a schedule unit and a text onto it, and lets the graft carry the
 * row's minimum time and its sub-list's weight table across.
 *
 * The window projects this into a [SchedulerState] to draw it (see `DefaultSubtreeProjection.kt`); the live
 * tree is never touched by that projection.
 *
 * **[boundCells] is the switch**, one entry per cell whose switch is **off**:
 *  - **on** (the default — the cell is *not* in the set): the graft mints a **brand new task** each time,
 *    copying this template task's title and fields, so every cell built from the row is its own task;
 *  - **off** (the cell is in the set): the graft points the new cell at **this cell's own `taskId`**, so
 *    every cell built from the row *mirrors* that one task. Where that task belongs to the live tree — the
 *    row was pointed at it through the ordinary Change Task menu — this is the PRD's "points at one existing
 *    task", unchanged.
 *
 * A cell that leaves the tree takes its entry with it; the set is filtered against [tree] on capture, so it
 * can never name a cell the template no longer holds.
 */
data class DefaultSubtreeTemplate(
    val tree: TreeSnapshot,
    val expanded: Set<CellId> = emptySet(),
    val boundCells: Set<CellId> = emptySet(),
) {
    companion object {
        /**
         * The template an account starts with, and what a payload written before this shape decodes to: one
         * empty placeholder row under the usual root, i.e. the same tree [SchedulerState.empty] begins with.
         *
         * Built here rather than by calling [SchedulerState.empty] because that would recurse — the empty
         * state's own `defaultSubtree` field defaults to this very value.
         */
        fun empty(): DefaultSubtreeTemplate = DefaultSubtreeTemplate(tree = emptyTree())

        /** The bare tree of [empty], reused by the codec when it migrates an older template shape. */
        fun emptyTree(): TreeSnapshot {
            val placeholderId = CellId("cell/root/0")
            // The template is a drawing with NO root row (its root list is parentless — see
            // [SchedulerDomain.rootCellId]), but it still carries the root task itself: that is what
            // `projectDefaultSubtree` roots the template at, and what its percentages are a share of.
            val tasks =
                mapOf(
                    WellKnownIds.ROOT_TASK to
                        Task(
                            id = WellKnownIds.ROOT_TASK,
                            title = SchedulerDomain.ROOT_TASK_TITLE,
                            childListId = WellKnownIds.ROOT_LIST,
                        ),
                )
            return TreeSnapshot(
                cells =
                    mapOf(
                        placeholderId to
                            Cell(id = placeholderId, parentListId = WellKnownIds.ROOT_LIST, taskId = null),
                    ),
                lists =
                    mapOf(
                        WellKnownIds.ROOT_LIST to
                            CellList(
                                id = WellKnownIds.ROOT_LIST,
                                parentCellId = null,
                                cellIds = listOf(placeholderId),
                            ),
                    ),
                tasks = tasks,
                titleToTaskIds = SchedulerDomain.buildTitleIndex(tasks),
                nextTaskCounter = 0,
                nextCellCounter = 1,
            )
        }
    }
}

data class SchedulerState(
    val rootListId: CellListId,
    val lists: Map<CellListId, CellList>,
    val cells: Map<CellId, Cell>,
    val tasks: Map<TaskId, Task>,
    val titleToTaskIds: Map<String, List<TaskId>>,
    val expanded: Set<CellId>,
    val selection: SchedulerSelection,
    val editSession: SchedulerEditSession? = null,
    val histories: SchedulerHistories = SchedulerHistories(),
    val nextTaskCounter: Int = 0,
    /** Monotonic suffix for `cell/{listId}/{n}` ids; avoids collisions between paste inserts and auto-expansion. */
    val nextCellCounter: Int = 1,
    /** In-memory clipboard for copy/paste (not persisted). */
    val clipboard: List<String> = emptyList(),
    /**
     * The named alternative **task trees** of this account, in creation order (see [TaskTreeEntry]) — the
     * selector above the task tree lists these. Authoritative user data: persisted **and** synced, so every
     * device of the account sees (and works in) the same set. Empty until the user creates the first one,
     * which is why a payload written before the selector existed needs no migration: it simply decodes with
     * no trees and an unnamed live tree.
     */
    val taskTrees: List<TaskTreeEntry> = emptyList(),
    /**
     * The [TaskTreeEntry] the live tree currently *is*, or `null` when the tree has never been named (the
     * default for a fresh/legacy account). Authoritative and synced with [taskTrees]: the live tree fields
     * and this id travel together, so switching tree on one device switches it everywhere.
     */
    val activeTaskTreeId: TaskTreeId? = null,
    /** Monotonic suffix for `tree/{n}` ids; never reused, so a deleted/renamed tree can't collide. */
    val nextTaskTreeCounter: Int = 0,
    /**
     * PRD §8/§9 task panels: the calendar blocks in the schedulable window — both scheduler-generated
     * (`auto`) panels and user-authored ones, with `pinned` panels surviving a reschedule (see
     * [TaskPanel]). Persisted user/scheduler data that lives outside [TreeSnapshot]: *manual* panel-list
     * edits (PRD §8) go through the [HistoryCategory.Calendar] stack, not the tree snapshot. An
     * automatic scheduling run (PRD §9) is derived from the state and is NOT recorded in any history.
     */
    val panels: List<TaskPanel> = emptyList(),
    /**
     * `docs/scheduler_input_requirements.md`: **the hidden tm_levels** — the parts of the blocks the user placed
     * that a block of a higher level stands over ([org.example.project.scheduler.model.HiddenPanel]). On no timeline:
     * [panels] is the overlap of the levels as it stands, and only
     * [org.example.project.scheduler.domain.TimelineLevels.settle] moves a piece between the two, at a calendar edit.
     * Authoritative: persisted, synced by rows, undone with the edit that hid them.
     */
    val hiddenPanels: List<org.example.project.scheduler.model.HiddenPanel> = emptyList(),
    /**
     * `docs/scheduler_score.md` § *The rules repeat*: **the repeating part of the set of rules** the last fill
     * returned, when its continuation settled into a repeating run sequence — the rules past the materialized
     * [panels] are this cycle, unrolled on the schedulable clock over the environment
     * ([org.example.project.scheduler.domain.ScheduleFill.unroll]). Derived and **in memory only**: never
     * persisted, never synced, never in `schedulingSignature`; a restart or a pull simply starts without one
     * and the next fill finds it again.
     */
    val scheduleCycle: org.example.project.scheduler.model.ScheduleCycle? = null,
    /**
     * `docs/scheduler/scheduler requirements.md` asks for no task anywhere, so the plan may leave schedulable time to nobody:
     * **the stretches ahead of the line the last fill decided to leave empty** (`ScheduleFill.Result.idle`). What tells
     * a hole the plan chose from a hole a moved break left behind (`SchedulerDomain.planMismatchAtLine`). Derived and
     * **in memory only**, like [scheduleCycle]: a restart starts without it, and the next fill finds it again.
     */
    val plannedIdle: List<org.example.project.scheduler.model.TaskTimeRange> = emptyList(),
    /**
     * Anomaly 2026-10-11 (*"when I changed the starting time of the Sleep period, it froze a moment"*): **how many
     * times the user rewrote the RECORDS** — work removed from the calendar, hidden under a period laid over the past
     * or given back as one left. The records are outside [org.example.project.scheduler.domain.SchedulerDomain.schedulingSignature]
     * (the advance banks them all day), so this is what tells the engine to run again for such a change
     * (`SchedulerEngine.launchRuleChangeReschedule` watches it beside the signature) — the reducer itself never plans
     * for it: it did, on the thread the edit came in on. A request and nothing else: **in memory only**, like
     * [scheduleCycle], never persisted or sent, kept across a pull ([withLocalViewStateFrom]).
     */
    val recordRewrites: Int = 0,
    /** Monotonic suffix for `panel/{n}` ids; never reused, so undo need not roll it back. */
    val nextPanelCounter: Int = 0,
    /**
     * PRD §7 Automatic Schedule Switch: while off, the §9 calculation events that update the schedule
     * are deferred until it is turned back on. Persisted (defaults on). Toggling it is not undoable.
     */
    val automaticSchedule: Boolean = true,
    /**
     * The app's **global volume** in `0..1` (user spec 2026-10-02): how loud every sound the app itself makes is —
     * the voice and an alarm's or a timer's ring — under the device's own volume. The Search window's "Sound
     * setting" element holds its slider. A setting: persisted and synced (defaults to full), not undoable.
     */
    val soundVolume: Double = 1.0,
    /**
     * User rule 2026-10-06: the balance of the score's two criteria ([DEFAULT_MINIMUM_TIME_WEIGHT]) — set in the
     * calendar's configuration section. A RULE of the account, not a resource of a device: it changes which plan is
     * best, and plans made on two devices compete on ONE score, so it is authoritative (persisted and synced) and a
     * change of it re-plans (`SchedulerDomain.schedulingSignature`). Not undoable, like the other settings.
     */
    val minimumTimeWeight: Double = DEFAULT_MINIMUM_TIME_WEIGHT,
    /**
     * `server-quota.md` § *Near the limit, the server forgets* (user rule 2026-11-03): the most the project's database may
     * hold, set on the Settings page — never above a tenth of the free tier's ([ServerBudget.serverLimitOf]). An account
     * setting: persisted and synced. Not applied until the server forgets.
     */
    val serverDatabaseLimitBytes: Long = org.example.project.scheduler.domain.ServerBudget.databaseBudgetBytes,
    /** The same, for this device's own database ([ServerBudget.deviceLimitOf]). This device's setting: persisted, never synced. */
    val deviceDatabaseLimitBytes: Long = org.example.project.scheduler.domain.ServerBudget.DEFAULT_DEVICE_LIMIT_BYTES,
    /**
     * PRD §7 the window the user is currently focused on — any window of the app, the task tree included.
     * Every history chord is relative to it (PRD §5/§6), each unit is stamped with it, and it gates which
     * surface catches letter typing (PRD §8). Persisted with the rest of the app state.
     */
    val focusedWindow: HistoryWindow = HistoryWindow.Tree,
    /**
     * Which copy of [focusedWindow] has the focus: `""` for the window itself, else the copy's suffix (`"#2"`,
     * the head's ⧉). Persisted with [focusedWindow], local like it (anomaly 2026-10-14): the copies come back after a
     * restart, so the focus must come back on the copy — kept in memory only, "timers Search" (`Search#3`) came back
     * as the Search window itself ("Claude quota"), and that is where the focus went.
     */
    val focusedInstance: String = "",
    /**
     * PRD §6 (user rule 2026-10-01: a History Unit for almost every user action): the undos and redos of changes
     * kept OUTSIDE this state — a Search window's configuration, a window's layout, the lateral menu's buttons
     * ([ExternalDelta]) — waiting for `App`, which holds those, to put them back. Each has a rising [ExternalRestore.seq]
     * so `App` applies each once and in order. Transient: never persisted, never synced, never in the fingerprint; the
     * last [MAX_EXTERNAL_RESTORES] only.
     */
    val externalRestores: List<ExternalRestore> = emptyList(),
    /**
     * PRD §8 Overlap Mode: whether `O` has armed "allow overlap" for the next calendar move/resize.
     * Transient session state, not persisted and not undoable.
     */
    val overlapArmed: Boolean = false,
    /**
     * PRD §14 Chores Manager: the standalone list of chores (title + spanning time in days). Persisted
     * (survives sessions) but, like the panels/switch, lives outside the [TreeSnapshot] — editing it is
     * not routed through the Undo/Redo tree history.
     */
    val chores: List<ChoreEntry> = emptyList(),
    /**
     * PRD §18 Alarms: the alarms the account's phones ring at (edited in the left-menu Alarms window).
     * Authoritative user data — persisted **and synced**, like the reminders and the sleep schedule; each
     * phone arms its own OS-level alarm from this list, so a ring needs no server round-trip. Empty by
     * default (a fresh account has no alarm).
     */
    val alarms: List<org.example.project.scheduler.model.AlarmEntry> = emptyList(),
    /**
     * PRD §18 Timers: the countdowns in the Alarms window's **Timers** section. Authoritative user data,
     * persisted **and synced** exactly like [alarms] — including whether each one is **running**
     * (`TimerEntry.endsAtMillis`), which is an absolute instant no other field can recompute, so starting a
     * timer on one device makes every device of the account ring at its end. The remaining time is derived
     * from that instant and the now-line, so a counting-down timer writes nothing and never moves the sync
     * fingerprint on a tick. Empty by default (a fresh account has no timer).
     */
    val timers: List<org.example.project.scheduler.model.TimerEntry> = emptyList(),
    /**
     * PRD §18 Chronos: the chronometers in the Alarms window's **Chronos** section. Authoritative, persisted
     * **and synced** like [timers] — whether each one runs included (`ChronoEntry.startedAtMillis`, an absolute
     * instant), so one started on the desktop reads the same on the phone. The time shown is derived from it and
     * the now-line, so a running chrono writes nothing. Empty by default.
     */
    val chronos: List<org.example.project.scheduler.model.ChronoEntry> = emptyList(),

    /** User rule 2026-11-01: the account's workplace setups: windows to open at one press, persisted and synced like [chronos]. */
    val workplaceSetups: List<org.example.project.scheduler.domain.WorkplaceSetup> = emptyList(),

    /**
     * User rule 2026-11-25: **the contexts' defaults the user changed** ([org.example.project.scheduler.domain.ContextDefault],
     * [org.example.project.scheduler.domain.ContextDomain]) — one per context changed, none where the code's default holds.
     * Authoritative, persisted and synced like [workplaceSetups].
     */
    val contextDefaults: List<org.example.project.scheduler.domain.ContextDefault> = emptyList(),

    /**
     * User rule 2026-11-19: the account's **md elements** — markdown texts, each associated with the elements it is about
     * ([org.example.project.scheduler.domain.MdElement]); persisted and synced like [workplaceSetups]. They hold what a task's
     * text held ([org.example.project.scheduler.domain.MdDomain.liftTaskTexts]).
     */
    val mdElements: List<org.example.project.scheduler.domain.MdElement> = emptyList(),

    /** User 2027-01-01: the account's audios and playlists ([org.example.project.scheduler.domain.AudioElement]): persisted and synced like [mdElements], never a file of theirs. */
    val audios: List<org.example.project.scheduler.domain.AudioElement> = emptyList(),
    val playlists: List<org.example.project.scheduler.domain.PlaylistElement> = emptyList(),

    /**
     * User rule 2026-11-19: the account's **presence ratio target evolutions**
     * ([org.example.project.scheduler.domain.PresenceEvolution]) - scheduling rules, persisted and synced like [mdElements].
     */
    val presenceEvolutions: List<org.example.project.scheduler.domain.PresenceEvolution> = emptyList(),


    /** User rule 2026-11-02: which element is a parent of which, a category of what it is carried by; synced like [chronos]. */
    val elementLinks: List<org.example.project.scheduler.domain.ElementLink> = emptyList(),
    /** User request 2026-11-29: when each category was given to what carries it ([org.example.project.scheduler.domain.CategoryTime]); synced like [elementLinks]. */
    val categoryTimes: List<org.example.project.scheduler.domain.CategoryTime> = emptyList(),
    /** User rule 2026-11-29: what a press on an element's row does, as the user set it ([org.example.project.scheduler.domain.PressBinding]); synced like [elementLinks]. */
    val pressBindings: List<org.example.project.scheduler.domain.PressBinding> = emptyList(),
    /**
     * User rule 2026-12-16: **every device's windows**, as each device published them ([org.example.project.scheduler.domain.DeviceWindow]):
     * which are open, where, how large, reduced or filled, their configurations, and the device's other view rows. Synced
     * one row each; each device writes its own rows alone ([org.example.project.scheduler.domain.DeviceWindows.publish]),
     * so the three-way merge never meets two edits of one row, and `App` publishes again whenever a load, a pull or
     * another account's partition gives it a list that is not what it last published.
     */
    val deviceWindows: List<org.example.project.scheduler.domain.DeviceWindow> = emptyList(),
    /**
     * User 2026-12-16: **how each element's row is drawn**, where the user set it ([org.example.project.scheduler.domain.ElementDisplayModes]):
     * one row per element not drawn as a plain row. Synced like [pressBindings].
     */
    val displayModes: List<org.example.project.scheduler.domain.ElementDisplayMode> = emptyList(),
    /**
     * `docs/general/window_row.md` § *Elements*: **the "associations" list of every element** but an md element, which keeps its
     * own ([org.example.project.scheduler.domain.MdElement.of]); read and written through
     * [org.example.project.scheduler.domain.Associations] alone. Synced.
     */
    val associations: List<org.example.project.scheduler.domain.ElementAssociation> = emptyList(),
    /** `docs/general/window_row.md` § *Elements*: **the lists of elements the user made on an element and titled** ([org.example.project.scheduler.domain.ElementLists]). Synced one row each. */
    val elementLists: List<org.example.project.scheduler.domain.ElementList> = emptyList(),
    /**
     * `docs/general/directed graph.md`: **the elements that are a category of another without being a category object** (the task A of
     * the task F); read and written through [org.example.project.scheduler.domain.ElementCategories] alone. Synced one row each.
     */
    val elementCategories: List<org.example.project.scheduler.domain.ElementLink> = emptyList(),
    /** `docs/general/directed graph.md`: **the category sub-list each element is in**, through [org.example.project.scheduler.domain.ElementCategories] too. Synced one row each. */
    val categorySubLists: List<org.example.project.scheduler.domain.CategorySubListMember> = emptyList(),
    /** `docs/general/directed graph.md`: **the "anti-category", "anti-sub" and "forbidden mid-node" lists** ([org.example.project.scheduler.domain.GraphRules]). Synced one row each. */
    val graphRules: List<org.example.project.scheduler.domain.GraphRule> = emptyList(),
    /** `docs/general/directed graph.md`: **the priority of a task relative to one it is under by its categories**, where the user states it. Synced one row each. */
    val categoryPriorities: List<org.example.project.scheduler.domain.CategoryPriority> = emptyList(),
    /** `docs/general/window_row.md` § *Elements*: **the priority the user stated for an element that is no task** ([org.example.project.scheduler.domain.ElementPriorities]). Synced one row each. */
    val elementPriorities: List<org.example.project.scheduler.domain.ElementPriority> = emptyList(),
    /**
     * User 2026-12-16: **the default configurations past the first** — level n ≥ 2 of a kind's, what level n − 1 goes back
     * to; a level with no row follows its default ([org.example.project.scheduler.domain.DefaultLevels]). Synced one row each.
     */
    val defaultLevels: List<org.example.project.scheduler.domain.DefaultLevel> = emptyList(),
    /**
     * User 2026-12-16: **the "New …" rows that hold their own value of an action though it is empty** ("key|Action"), so
     * they do not follow their default ([org.example.project.scheduler.domain.ElementDefaults]). Synced, merged as a set.
     */
    val heldValues: List<String> = emptyList(),
    /**
     * User rule 2026-10-03: the account's **quotas** ([org.example.project.scheduler.model.QuotaEntry]). Authoritative,
     * persisted and synced like [chronos]; a quota's progression is derived and never stored.
     */
    val quotas: List<org.example.project.scheduler.model.QuotaEntry> = emptyList(),
    /**
     * PRD §15 Screen breaks: the periodic screen breaks to weave into the auto schedule. A hardcoded set in
     * production (seeded by [org.example.project.scheduler.ui.TaskSchedulerViewModel] from
     * [org.example.project.scheduler.domain.SchedulerDomain.DEFAULT_SCREEN_BREAKS]); empty by default so the
     * scheduler tests that assert exact schedules see no screen breaks unless they opt in.
     */
    val screenBreaks: List<org.example.project.scheduler.model.ScreenBreak> = emptyList(),
    /**
     * PRD §15 Screen breaks: whether the calendar window draws the screen breaks. A purely cosmetic display
     * preference (persisted, not undoable) — when off, screen-break blocks are hidden and two same-task panels
     * separated only by a hidden screen break render as one merged block. The underlying panels and the
     * scheduling (and the screen-break notifications) are unaffected; the real spanning time never changes.
     */
    val showScreenBreaks: Boolean = false,
    /**
     * `docs/scheduler/scheduler requirements.md`, user rule 2026-11-18: **`q`, the "allocated resources quantity" hyperparameter**,
     * in [0, 1] — *"balances between resource usage economy (0) and optimization problem-solving (1). When q is lower,
     * then a rules generator run will be faster and use less CPU resources … At 1, the generator uses all the time the
     * pace allows finding the best arrangement."* Each ten-minute step of a run searches `q` of what the ten-second pace
     * leaves it (`SchedulerEngine.stageSearchMillis`). It replaces the time limit after a change (2026-10-04), which
     * stopped a run wherever it had reached. A resource of THIS device: local-only like the view state, persisted, never
     * synced. **Null — the default — is the device's automatic one** ([DevicePlanResources], user rule 2026-11-30); read
     * the `q` in force through [planQ], never this field.
     */
    val planResources: Double? = null,
    /**
     * User rule 2026-10-18: **every sound of the app off on this device** — no voice, no notification sound, no alarm,
     * timer or reminder ringing, no cue (`AlertSettings.heard`, the engine's one gate; the notifiers post silently).
     * THIS device's, like [planResources] (the user chose it: muting the desktop at work leaves the phone's
     * morning alarm ringing): persisted locally, never synced.
     */
    val soundMuted: Boolean = false,
    /**
     * docs/general/window_row.md § *caller*: whether a pop-up is placed *"as far away as possible from the bottom right"* —
     * a switch of the left-side menu. Of this device's screen: local-only, one History Unit like the other switches.
     */
    val popupsFarFromBottomRight: Boolean = true,
    /**
     * What the line of a build before 2026-12-25 crossed, with somebody at a screen, of each period the user stated that is or
     * carries "no screen", by panel id ([PeriodCrossing]): no line crosses one any more. The line's own history on THIS device:
     * persisted locally, never synced, and outside `schedulingSignature`.
     */
    val periodCrossings: Map<String, PeriodCrossing> = emptyMap(),
    /**
     * PRD §14 Reminders: whether the calendar window draws the reminder tags. A purely cosmetic display
     * preference (persisted, not undoable) — when off, reminder tags are hidden. The underlying chores and
     * their scheduling/checked state are unaffected.
     */
    val showReminders: Boolean = true,
    /**
     * PRD §8: whether the calendar window is in its **Day** display mode (one day flowing across the columns)
     * rather than the default **Week** one. A display preference of this device like the two switches above —
     * persisted, never synced, not undoable. Until 2026-10-02 it lived in Compose state only, so every launch
     * came back in Week mode.
     */
    val calendarDayMode: Boolean = false,
    /**
     * **The generated script in force** (`docs/scheduler/scheduler requirements.md`): who published it and for which
     * rules, how far it places, and its instructions that wait for their trigger — when to run the generator again
     * above all, which is what the engine runs it on. What it has placed ahead of the line is the plan's own content of
     * [panels]; both are written by the same reductions, the ones a run of a generator publishes with
     * ([SchedulerIntent.RefreshSchedule], [SchedulerIntent.ExtendSchedule], [SchedulerIntent.EndPlanRun], an adoption
     * of the elected device's rules, the in-reducer re-plans) and by nothing else.
     *
     * [org.example.project.scheduler.domain.GeneratedScript.INITIAL] — *"only an instruction to run the rules
     * generator once as soon as possible"* — until one has run, and after a pull (which replaces the derived panels a
     * script placed). A restart is not a rule change: the engine keeps the script it finds where it was found for the
     * rules in force, and what it placed with it. The user edits it too ([SchedulerIntent.EditScript]).
     *
     * Derived: persisted locally, never on the wire (neutralized by [withLocalViewStateNeutralized]), and not carried
     * across a pull — the pulled state has nothing it placed.
     */
    val script: org.example.project.scheduler.domain.GeneratedScript = org.example.project.scheduler.domain.GeneratedScript.INITIAL,
    /**
     * PRD §11/§15: whether the app SPEAKS. Every notification it posts is also said aloud — the task to do
     * now, a screen break's start and end, the wind-down, an alarm, a chord's receipt — because a
     * notification exists to reach a user who is not looking at OmniApp, and one that only appears in a
     * corner of a screen they are not watching does not.
     *
     * The phrase is the notification's own text, except for the two cues PRD §15 fixes word for word (the
     * look-away's "look 20 feet away" and its "resume your work"), which keep their pre-rendered recording.
     *
     * This switch governs the spoken half alone: with it off the notifications still post, silently. The
     * account's [notificationsEnabled] governs BOTH — a mute that went on talking would not be a mute. On by
     * default; persisted + synced (its persisted name is still `lookAwayVoiceEnabled`, which is what it was
     * when it only governed the look-away cue), not undoable.
     */
    val notificationVoiceEnabled: Boolean = true,
    /**
     * PRD §11 Notifications: whether the app posts system notifications at all — the lateral menu's
     * **Notifications** switch and the system-wide `Ctrl+Shift+Alt+N` chord
     * ([org.example.project.scheduler.platform.GlobalShortcut.ToggleNotifications]).
     *
     * Off silences **every** notification the app would post, the system-wide chords' own receipts included:
     * they all funnel through `SchedulerEngine.notifyUser`, and a mute that let one class of them through
     * would not be a mute. It silences the SPOKEN half too (every notification has a voice —
     * [notificationVoiceEnabled] is the switch for that half alone) and says nothing about the schedule: a
     * break still starts and ends where it did, silently.
     *
     * It never suppresses the **record**: [notificationLog] is appended before the platform call, so the
     * History window's Notifications column lists what the app decided to say whether or not the OS was told
     * to show it (which is also why that column was never proof of delivery). On by default, so a payload
     * written before the switch existed keeps exactly the behaviour it had. Persisted + synced (an
     * account-wide preference, like the voice switch beside it); not undoable.
     */
    val notificationsEnabled: Boolean = true,
    /**
     * The user's sleep schedule (a nightly window the §9 task fill and the §15 screen-break projection must
     * leave empty; see [org.example.project.scheduler.domain.SchedulerDomain.sleepPanels]). **Null by
     * default** so the scheduler tests that assert exact schedules see no sleep window unless they opt in;
     * production is seeded with [org.example.project.scheduler.domain.SchedulerDomain.DEFAULT_SLEEP] by
     * [org.example.project.scheduler.ui.TaskSchedulerViewModel]. Persisted; not undoable.
     */
    val sleep: org.example.project.scheduler.model.SleepSchedule? = null,
    /**
     * The Sleep/Work toggle (left-menu control): when the user presses **Sleep** (deliberately going away),
     * this is set to the next scheduled wake instant (epoch millis) — the button then reads **Work**. `null`
     * means working (the button reads **Sleep**). On launch the ViewModel resets it to `null` if the wake
     * instant has passed (see [org.example.project.scheduler.ui.TaskSchedulerViewModel]); until then a restart
     * keeps the sleeping state so the user needn't re-press Sleep. The external Realtime listener reads the
     * account's mode (mirrored to the `account_state` table on every toggle) to suppress the pause-end cue
     * while sleeping. Persisted + synced (authoritative, user-authored); not undoable.
     */
    val sleepingUntilMillis: Long? = null,
    /**
     * The instant the current Sleep/Work sleep session began (the user pressed **Sleep**), or `null` when
     * working. While the toggle is on, the calendar renders a live "Sleep" band `[sleepingSinceMillis, now]`
     * that grows to the now-line; when the toggle goes off (or the wake instant lapses) the reducer
     * finalizes that span as a persisted past "Sleep" panel and clears this (PRD §17 — past sleep is a
     * recorded fact, not a projection of the schedule). Persisted so a restart mid-sleep keeps the band;
     * a payload written before this field decodes to null.
     */
    val sleepingSinceMillis: Long? = null,
    /**
     * When each set of guided squeeze-blinks heard to its end began ([org.example.project.scheduler.domain.BlinkSet]), on
     * any device of the account, over the last days ([org.example.project.scheduler.domain.BlinkSet.KEPT_MILLIS]), in order. Persisted + synced:
     * nothing else tells that a set was done, and where the next ones are is read from it whichever device the user is at. Written by the engine; in no history.
     */
    val blinkSets: List<Long> = emptyList(),
    /** `docs/scheduler/default constraints and optimization goals.md` § *Eye breaks*, as the user changed it; null: as it is written. Persisted and synced. */
    val eyeGoals: List<org.example.project.scheduler.model.EyeGoal>? = null,
    /** The same, for the squeeze-blinks. */
    val blinkGoal: org.example.project.scheduler.model.BlinkGoal = org.example.project.scheduler.model.BlinkGoal(),
    /**
     * `docs/scheduler/default constraints and optimization goals.md`: the user's five modes ([org.example.project.scheduler.domain.LineMode]) as they
     * were switched on and off, each switch at its instant: what is behind the chip was lived in the modes that were on there. Empty:
     * those on by default. Persisted and synced; each switch is undone on its own.
     */
    val modeSwitches: List<org.example.project.scheduler.domain.ModeSwitch> = emptyList(),
    /**
     * What switching a mode on or off does to the others, where the user made it other than the default
     * ([org.example.project.scheduler.domain.LineModes.actionOf]): "<mode>|on" or "<mode>|off" → "+<mode>,-<mode>". Persisted and synced.
     */
    val modeActions: Map<String, String> = emptyMap(),
    /**
     * PRD §4 **Default sub-tree**: the template grafted under every task the user creates by typing into an
     * empty cell — a tree of titles, each either minting a fresh task id or bound to one existing task (see
     * [org.example.project.scheduler.model.DefaultSubtreeNode]). Authoritative user data (nothing re-derives
     * it): persisted **and** synced, like the alarms. Empty by default, and a payload written before the
     * window existed decodes to empty, which is also what [defaultSubtreeEnabled] = false means in practice.
     */
    val defaultSubtree: DefaultSubtreeTemplate = DefaultSubtreeTemplate.empty(),
    /**
     * The template's tree's in-flight Edit Mode session. It keys a cell of [defaultSubtree]'s tree, not of the live one, so
     * it cannot share the live tree's field (its selected cells are a section's, [searchSelections]).
     *
     * **Deliberately not persisted and not synced** — local view state (docs/invariants/persistence.md). Keeping it out of
     * the payload also keeps it out of the sync fingerprint for free, so moving the caret in the template can never enqueue
     * a push.
     */
    val defaultSubtreeEditSession: SchedulerEditSession? = null,
    /**
     * PRD §7 *Search*: the same three for the sub-trees the Search window's expanded task rows show
     * ([projectSearchSubtree]) — facts about that window, not about the tree, so a cell open or selected there
     * is not open or selected in the tree. **Deliberately not persisted and not synced**: a selection — and here an
     * expansion — is local view state (docs/invariants/persistence.md).
     *
     * **The cells open are each Search window's own, by its id** (anomaly 2026-11-19: *"I turned 'Menu keeps open rows'
     * off, expanded some task rows, closed the window and clicked on 'Task trees' again, but the task rows are expanded as
     * when I closed the window"* — one set for every window, which no window's open rows nor its button held). "" is a
     * sub-tree drawn in no window with an id. Each window keeps its own with its open rows ([SchedulerIntent.SetSearchExpanded]).
     */
    val searchExpanded: Map<String, Set<CellId>> = emptyMap(),
    /**
     * docs/general/window_row.md § *Row selection*: **each section of a Search window has its own selected rows** — here those that are
     * cells of a tree drawn in it, by the section's key ([SearchCells]; the template's tree included). A section with none
     * has no entry. Rows of its list are the window's own.
     */
    val searchSelections: Map<String, SearchCells> = emptyMap(),
    val searchEditSession: SchedulerEditSession? = null,
    /**
     * PRD §5 the selection of a window that is not drawn as a tree — the Search window's selected row (its
     * result key), the Task trees window's open entry (its id) — by [windowSelectionKey]. In the state rather
     * than in the window so `Alt+←` can put it back ([WindowSelectionDelta]); in memory only, like the other
     * windows' selections above.
     */
    val windowSelections: Map<String, String> = emptyMap(),
    /**
     * PRD §4/§7: whether the [defaultSubtree] policy is **currently applied** — the switch left of the
     * "Default sub-tree" button in the lateral menu. Off by default (and for every payload written before the
     * feature existed), so an existing account's cells keep behaving exactly as they did. Turning it off
     * leaves the template stored and every sub-tree it already produced untouched: it only stops *future*
     * cells from being seeded. Persisted + synced; not undoable (like the §7 automatic-schedule switch).
     */
    val defaultSubtreeEnabled: Boolean = false,
    /** User 2027-01-01: the devices that say it is sleep time and close the app ([org.example.project.scheduler.domain.Bedtime]). Persisted + synced; one History Unit. */
    val bedtimeDevices: org.example.project.scheduler.domain.BedtimeDevices = org.example.project.scheduler.domain.BedtimeDevices.Every,
    /**
     * PRD §13 **deep copy**: the maximum number of levels a copy takes — **one number for the whole
     * account**, not a per-copy question. The deep-copy window opens on it and writes it back, and §4's
     * Ctrl+C / Ctrl+X then copy by it without asking anything (ADR 0012). Authoritative user-authored
     * setting: persisted + synced, and (like the §7 switch) not an Undo/Redo unit. A payload written before
     * the setting existed decodes to [org.example.project.scheduler.domain.SchedulerDomain.DEEP_COPY_DEFAULT_DEPTH].
     */
    val deepCopyMaxDepth: Int = SchedulerDomain.DEEP_COPY_DEFAULT_DEPTH,
    val deepCopyUnlimited: Boolean = false,
    /**
     * PRD §14/§18: **what a new alarm, timer and reminder start with** — the account's default configuration of
     * each ([org.example.project.scheduler.domain.NewElementDefaults], which is the one place a new element is
     * built from them). Kept as elements of their kind, but settings only: no id, no name, no time of day, no
     * run. Authoritative user-authored settings: persisted + synced, and — like the deep-copy depth beside them
     * — not an Undo/Redo unit. A payload written before they existed decodes to the built-in defaults.
     */
    val newAlarmDefaults: org.example.project.scheduler.model.AlarmEntry =
        org.example.project.scheduler.domain.NewElementDefaults.ALARM,
    val newTimerDefaults: org.example.project.scheduler.model.TimerEntry =
        org.example.project.scheduler.domain.NewElementDefaults.TIMER,
    val newReminderDefaults: org.example.project.scheduler.model.ChoreEntry =
        org.example.project.scheduler.domain.NewElementDefaults.REMINDER,
    /**
     * User rule 2026-10-03: what a new quota starts with — edited through the quota actions of an added "New quota"
     * creation row in the Search window. The alarms' rule: settings only, persisted + synced, not an Undo/Redo unit.
     */
    val newQuotaDefaults: org.example.project.scheduler.model.QuotaEntry =
        org.example.project.scheduler.domain.NewElementDefaults.QUOTA,
    /** User rule 2026-11-02: what a new workplace setup starts with, its OS and its windows. The quotas' rule. */
    val newWorkplaceDefaults: org.example.project.scheduler.domain.WorkplaceSetup =
        org.example.project.scheduler.domain.NewElementDefaults.WORKPLACE,
    /**
     * User rule 2026-10-18: **when a new alarm / reminder is set** — its date (an alarm's) and its time of day, part of
     * its default configuration ([org.example.project.scheduler.domain.NewElementTimes]). Authoritative, persisted +
     * synced, not an Undo/Redo unit. A payload written before they existed decodes to the kind's own
     * ([org.example.project.scheduler.domain.NewElementDefaults.ALARM_TIMES]…).
     */
    val newAlarmTimes: org.example.project.scheduler.domain.NewElementTimes = org.example.project.scheduler.domain.NewElementDefaults.ALARM_TIMES,
    val newReminderTimes: org.example.project.scheduler.domain.NewElementTimes = org.example.project.scheduler.domain.NewElementDefaults.REMINDER_TIMES,
    /**
     * User 2026-12-01: **what a new task starts with** — its naming chain and its categories
     * ([org.example.project.scheduler.domain.NewTaskDefaults]). Authoritative, persisted + synced, a settings unit. A
     * payload written before it decodes to the app's ("New task", the category "can use token").
     */
    val newTaskDefaults: org.example.project.scheduler.domain.NewTaskDefaults = org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT,
    /**
     * User 2026-12-01: **what the app has put in this account once** — a mark per default it ships after the account was
     * made ([org.example.project.scheduler.domain.TokenLimits.SEEDED]), so a default the user deleted is not put back.
     * Authoritative, persisted + synced, merged as a union; never removed.
     */
    val appSeeded: Set<String> = emptySet(),
    /**
     * PRD §13 deep copy: **what** a copy carries, beside how deep it goes — the three switches in the
     * deep-copy window (see [org.example.project.scheduler.domain.SchedulerDomain.CopyOptions]). Like
     * [deepCopyMaxDepth] these are **one answer for the whole account**, so §4's Ctrl+C / Ctrl+X and the
     * menu's "copy" obey what the window was last told; authoritative (persisted + synced) and not an
     * Undo/Redo unit. All three default to on, which is exactly what a payload written before they existed
     * behaved as.
     *
     * [copyIncludeIds] off makes the text foreign by construction — it pastes back as new tasks, template
     * and all (PRD §7) — [copyPriorityTables] off replaces each sub-list's weight table with the cell's
     * percentage of that sub-list, and [copyIncludeText] off leaves the §13 task text behind.
     */
    val copyIncludeIds: Boolean = true,
    val copyPriorityTables: Boolean = true,
    val copyIncludeText: Boolean = true,
    val copyIncludePriorityPercentages: Boolean = true,
    val copyIncludeMinimumTime: Boolean = true,
    /**
     * User 2026-11-27 (*"all the tree with only the id for each node"*): off, a deep copy writes each node that has an id
     * as its id alone, in place of its title ([SchedulerDomain.CopyOptions.includeTitles]).
     */
    val copyIncludeTitles: Boolean = true,
    val copyExcludeTitle: String = "",
    /**
     * PRD §5 the relative-priority window: the cells whose percentage is **pinned** while a relative
     * priority is retargeted, per (task, ancestor) pair (see [RelativePriorityPinKey]). Authoritative
     * user-authored data — it cannot be recomputed from anything else — so it is persisted **and** synced
     * like the alarms; a payload written before the window existed decodes to an empty map. Toggling a pin
     * changes no priority by itself, so (like the §7 switch) it is not an Undo/Redo unit. A pin naming a
     * cell that no longer exists is simply ignored, so a tree edit never has to prune this.
     */
    val relativePriorityPins: Map<RelativePriorityPinKey, Set<CellId>> = emptyMap(),
    /**
     * PRD §5 the **priority-weight window**: the inputs of each weight table the user has **pinned**, so a
     * pin holds its value while an optional-row edit scales the path around it. Per sub-list, because that
     * is the table a pin belongs to (see [PriorityWeightPin] for what one names).
     *
     * Authoritative user-authored data — the same class as the relative-priority pins above, and persisted
     * **and** synced for the same reason: nothing recomputes which fields the user decided to hold, and a
     * pin the desktop set is one the phone must honour. A payload written before pins were kept decodes to
     * an empty map, which is exactly the behaviour that build had (pins died with the window).
     *
     * Toggling a pin changes no priority, so it is not an Undo/Redo unit — but a pin's column is an INDEX,
     * so adding, deleting or moving a column carries the table's pins with it (`remapPriorityWeightPins`).
     * A pin naming a cell, a column or a list that no longer exists is simply ignored, so a tree edit never
     * has to prune this.
     */
    val priorityWeightPins: Map<CellListId, Set<PriorityWeightPin>> = emptyMap(),
    /**
     * PRD §5 the **task relations** window (the lateral menu's *Task relations* button): what the user has
     * done with each (task, relational target) pair — see [TaskRelationMark] and
     * [org.example.project.scheduler.domain.TaskRelationsDomain], which is the one reading of this map.
     *
     * Authoritative user-authored data: which pairs are worth keeping is a judgement nothing can recompute,
     * so it is persisted **and** synced like the pins beside it, and a payload written before the window
     * existed decodes to an empty map. Filing a pair changes no priority, so (like a pin) it is not an
     * Undo/Redo unit. Only the pairs the user has actually touched are held: the window's other source —
     * the optional rows of the priority-weight tables — is DERIVED from `CellList.optionalTaskIds`, and a
     * pair naming a task that no longer exists is simply reported as broken rather than pruned, so no tree
     * edit has to keep this in step.
     */
    val taskRelations: Map<TaskRelationKey, TaskRelationMark> = emptyMap(),
    /**
     * The links between the task trees' tasks ([org.example.project.scheduler.model.TaskLink], user rule 2026-10-20) —
     * a copied tree's tasks to the ones they copy, and the links set by hand. Authoritative, synced; a payload written
     * before links existed holds none, and its trees' shared ids are linked by being the same.
     */
    val taskLinks: List<org.example.project.scheduler.model.TaskLink> = emptyList(),
    /**
     * PRD §7 **"Switch task"**: the standing refusal the lateral-menu button (and its `Ctrl+Shift+Alt+Z`
     * chord) records — "the now-line is on this task; start something else here". See [ForcedTaskSwitch]
     * for why it is stated as the walk's `last` rather than as a ban, and for when it stops being live.
     * Authoritative: persisted **and** synced (the plan is the account's, not this device's); not undoable.
     * A payload written before the button existed decodes to null, i.e. no refusal outstanding.
     */
    val forcedSwitch: ForcedTaskSwitch? = null,
    /**
     * PRD §13 **"start this task now"**: the standing request the task cell's right-click menu records — "put
     * this task at the now-line". See [ForcedTaskStart] for why it is the mirror image of [forcedSwitch] and
     * for when it stops being live. Authoritative: persisted **and** synced (the plan is the account's, not
     * this device's); not undoable. A payload written before the entry existed decodes to null, i.e. nothing
     * asked for.
     */
    val forcedStart: ForcedTaskStart? = null,
    /**
     * PRD §7 **Keyboard shortcuts**: the chord the user has bound each system-wide
     * [org.example.project.scheduler.platform.GlobalShortcut] to, set in the keyboard-shortcuts window.
     *
     * Only the **overrides** are held — a shortcut the user has never rebound is simply absent and follows
     * [org.example.project.scheduler.platform.GlobalShortcut.defaultBinding], which is also what "reset"
     * puts back and what every payload written before the window could rebind anything decodes to. Read it
     * through [org.example.project.scheduler.platform.GlobalShortcutBindings], never directly, so a default
     * and an override are printed and claimed by the same code.
     *
     * Authoritative user-authored data (nothing re-derives it): persisted **and** synced — the chords are
     * the account's, not this device's, so the user's own keyboard follows them to every machine. And unlike
     * the other account-wide settings beside it, a rebinding **is** an Undo/Redo unit: it is a deliberate
     * one-gesture change to something the user can lose track of (the chord is struck with another window in
     * front, so a mis-capture is not visible from where they are sitting), and Ctrl+Z is the way back.
     */
    val shortcutBindings: Map<GlobalShortcut, ShortcutBinding> = emptyMap(),
    /**
     * `side-dev/README.md` § *Restrictive Period*: **the kinds of restrictive period this account has
     * defined**, in the order they were added. The two the README names itself
     * ([org.example.project.scheduler.domain.PeriodKinds.BUILT_IN]) are always available and are NOT in this
     * list — it holds the user's own, defined by the `+` in the task edit window's resilience section.
     *
     * A kind is only a NAME here, and deliberately so: a task's behaviour inside a period of that kind is its
     * own [org.example.project.scheduler.model.Task.resilience], which holds overrides only, so a kind
     * nobody has been given a value for gives *every* task the default `0` — the new period turns everybody
     * away until its own edit window lets somebody back in. That is what makes defining one free: there is
     * nothing to write to twenty tasks.
     *
     * Authoritative user-authored data: persisted, synced, and an ordinary content history unit.
     */
    val periodKinds: List<String> = emptyList(),
    /**
     * **The user's rules** (`docs/scheduler/scheduler requirements.md` R25–R49; `default constraints and optimization goals.md`'s
     * `given: TreeRules, rules`): a set of rules written in the formal syntax, read by the formal engine before every
     * plan ([org.example.project.scheduler.domain.UserRules]). Empty: none. Only a set the app accepts is ever stored
     * (R71: an impossible set is refused).
     *
     * Authoritative user-authored data: persisted, synced, an account setting and an Undo/Redo unit (`SettingsDelta`).
     */
    val userRules: String = "",
    /**
     * The **period edit window**'s per-kind setting: the **drawing** it wears on the calendar
     * ([org.example.project.scheduler.domain.PeriodKindStyle]). OVERRIDES only, like [shortcutBindings]: a kind
     * absent here is at [PeriodKinds.defaultStyle], so a built-in kind nobody edited costs nothing. Read it
     * through [periodKindConfig], never directly.
     *
     * Authoritative user-authored data: persisted and synced (one row per kind). Like defining a kind, an
     * account setting, and since 2026-10-01 an Undo/Redo unit (`SettingsDelta`).
     */
    val periodKindStyles: Map<String, PeriodKindStyle> = emptyMap(),
    /**
     * The **period edit window**'s combination rules ([org.example.project.scheduler.domain.PeriodCombination]):
     * wherever a rule's "when" formula holds, the kinds it implies are present too — what a kind carries with it
     * included (`when <kind> then …`). Starts at [PeriodKinds.DEFAULT_COMBINATIONS] (each computer layer with each
     * phone layer, real or fake, is "no screen"; sleep, before bed and the breaks bring "no screen"). Read through
     * [periodKindConfig], where the rules are made transitive.
     *
     * Authoritative user-authored data: persisted and synced (one row for the whole list — a handful of rules), an
     * account setting and, like the drawings, an Undo/Redo unit since 2026-10-01 (`SettingsDelta`).
     */
    val periodCombinations: List<org.example.project.scheduler.domain.PeriodCombination> = PeriodKinds.DEFAULT_COMBINATIONS,
    /**
     * PRD §5 **the account's categories**: every label a task can carry, in the order they were created,
     * each with the standing [org.example.project.scheduler.model.CategoryRule]s it imposes.
     *
     * A category is an object rather than a string on each task, which is what lets the row's *categories*
     * field offer the existing ones as identity rows (so a name already taken attaches that category instead
     * of minting a second one), lets a rename reach every task at once, and gives a rule somewhere to live.
     *
     * Authoritative user-authored data — nothing re-derives which labels exist or what they are worth — so it
     * is persisted, synced, and an ordinary content Undo/Redo unit. A payload written before categories
     * existed decodes to none. The *effect* of a rule is not stored: it is re-established on the cell weights
     * after every intent by [org.example.project.scheduler.domain.CategoryRules.settle], which is why the
     * rule and the tree can never say two different things.
     */
    val categories: List<Category> = emptyList(),
    /** Next `category/user/{n}` suffix; ids are never reused, exactly like the task and cell counters. */
    val nextCategoryCounter: Int = 0,
    /**
     * PRD §5: the message the app has to say back to an edit it **refused** because it would have broken a
     * category rule — "no contradiction would be allowed", said out loud rather than by silently doing
     * nothing. The refused intent left the state untouched; this is the only thing it wrote.
     *
     * Local-only view state of the most transient kind: it is neither persisted nor synced (it is not in the
     * encoded payload at all, so it cannot reach a peer or survive a restart) and it is neutralized for the
     * sync fingerprint like the rest of the view state. The app draws it as the one `MessagePopup` and
     * clears it with [SchedulerIntent.DismissCategoryRuleError].
     */
    val categoryRuleError: String? = null,
    /**
     * `docs/general/window_row.md` § *user edit errors*: the last edit the reducer refused — what to say and the change as
     * it would have been ([org.example.project.scheduler.domain.EditRefusal], the one funnel). Local-only like
     * [categoryRuleError], set with it and cleared with it ([SchedulerIntent.DismissCategoryRuleError]).
     */
    val editRefusal: org.example.project.scheduler.domain.EditRefusal? = null,
    /**
     * A bounded, local-only diagnostic log of the notification text the app has posted, shown as the
     * History Manager's **Notifications** column. A **rolling tail** capped at [MAX_NOTIFICATION_LOG] — the
     * most recent that many entries are kept and the oldest dropped (see [NotificationLogEntry]).
     * Derived / local-only: it never affects the sync fingerprint and is never adopted from a remote pull.
     */
    val notificationLog: List<NotificationLogEntry> = emptyList(),
    /**
     * A bounded, local-only diagnostic log of every Supabase HTTP call the app made, shown as the History
     * Manager's **Supabase usage** column so the account's draw-down on the Supabase **free-plan** limits
     * (egress bandwidth, Auth MAU, request count) is visible at a glance. A **rolling tail** capped at
     * [MAX_SUPABASE_USAGE_LOG] — the most recent that many are kept (see [SupabaseUsageEntry]). Derived /
     * local-only: it never affects the sync fingerprint and is never adopted from a remote pull.
     */
    val supabaseUsageLog: List<SupabaseUsageEntry> = emptyList(),
    /**
     * True only on the state [org.example.project.scheduler.state.projectDefaultSubtree] makes of the PRD §4
     * template — the one thing about that state the tree it is handed to cannot read off its own shape.
     *
     * It exists because the template and the live tree can hold the **same cell id**: both start from the
     * same bare tree (`cell/root/0` is in each of them on a fresh account), so "this cell is one of the
     * template's" is not a question `defaultSubtree.tree.cells` alone can answer — asked of the account's own
     * tree it says yes about its very first cell. The one rule that needs the answer is
     * [mirrorsLiveTaskInDefaultSubtree], and getting it wrong changes what deleting a cell of the real tree
     * does.
     *
     * Transient in the strongest sense: never encoded, never synced, never persisted, and false on every
     * state that is not that projection — `withDefaultSubtreeCapturedFrom` copies onto the live state, which
     * is where it is false.
     */
    val isDefaultSubtreeProjection: Boolean = false,
) {

    /**
     * Sleep/Work toggle: true when the user has pressed **Sleep** and the scheduled wake instant
     * ([sleepingUntilMillis]) has not yet passed at [nowMillis]. The button reads **Work** while sleeping and
     * **Sleep** while working.
     */
    fun isSleeping(nowMillis: Long): Boolean = sleepingUntilMillis?.let { nowMillis < it } ?: false

    /**
     * docs/invariants/persistence.md reconstructibility rule: the per-device **view state** that must never sync — it is only
     * useful to the local app, so switching it must not write the remote `scheduler_snapshot` and a pulled
     * remote snapshot must not adopt another device's value. It covers:
     *  - [focusedWindow] — PRD §7 window navigation (the tree vs. a floating window),
     *  - [selection] — which tree cell(s) are highlighted (cleared as a side effect of navigating away),
     *  - [showScreenBreaks] / [showReminders] / [calendarDayMode] — the calendar's cosmetic display switches,
     *  - the [HistoryCategory.WindowNav] and [HistoryCategory.Selection] history that records those moves,
     *  - [notificationLog] — the per-device diagnostic notification log (never synced, never adopted),
     *  - [supabaseUsageLog] — the per-device Supabase-usage diagnostic log (never synced, never adopted).
     * (Calendar *zoom* is likewise local, but it lives only in Compose UI state and is never persisted.)
     * The counters of the ids minted are the account's, but never go back: of two devices that sent theirs in the same
     * instant the account keeps the last, and the other would name a new block as one it has already named.
     *
     * [withLocalViewStateFrom] carries these fields from [other] (used when a remote pull replaces the rest
     * of the state), and [withLocalViewStateNeutralized] resets them to canonical constants so
     * [org.example.project.scheduler.persistence.SchedulerStateCodec.syncFingerprint] treats a view-only
     * change as no authoritative change (no push).
     */
    fun withLocalViewStateFrom(other: SchedulerState): SchedulerState =
        copy(
            focusedWindow = other.focusedWindow,
            focusedInstance = other.focusedInstance,
            windowSelections = other.windowSelections,
            selection = other.selection,
            showScreenBreaks = other.showScreenBreaks,
            planResources = other.planResources,
            deviceDatabaseLimitBytes = other.deviceDatabaseLimitBytes,
            soundMuted = other.soundMuted,
            popupsFarFromBottomRight = other.popupsFarFromBottomRight,
            periodCrossings = other.periodCrossings,
            showReminders = other.showReminders,
            calendarDayMode = other.calendarDayMode,
            notificationLog = other.notificationLog,
            supabaseUsageLog = other.supabaseUsageLog,
            categoryRuleError = other.categoryRuleError,
            editRefusal = other.editRefusal,
            recordRewrites = other.recordRewrites,
            nextTaskCounter = maxOf(nextTaskCounter, other.nextTaskCounter),
            nextCellCounter = maxOf(nextCellCounter, other.nextCellCounter),
            nextPanelCounter = maxOf(nextPanelCounter, other.nextPanelCounter),
            nextTaskTreeCounter = maxOf(nextTaskTreeCounter, other.nextTaskTreeCounter),
            nextCategoryCounter = maxOf(nextCategoryCounter, other.nextCategoryCounter),
            histories = histories
                .withCategory(HistoryCategory.WindowNav, other.histories.forCategory(HistoryCategory.WindowNav))
                .withCategory(HistoryCategory.Selection, other.histories.forCategory(HistoryCategory.Selection))
                .withCategory(HistoryCategory.SearchText, other.histories.forCategory(HistoryCategory.SearchText)),
        )

    /** See [withLocalViewStateFrom]: the local-only view state reset to canonical constants for the fingerprint. */
    fun withLocalViewStateNeutralized(): SchedulerState =
        copy(
            focusedWindow = HistoryWindow.Tree,
            focusedInstance = "",
            windowSelections = emptyMap(),
            selection = SchedulerSelection(),
            showScreenBreaks = false,
            planResources = null,
            deviceDatabaseLimitBytes = org.example.project.scheduler.domain.ServerBudget.DEFAULT_DEVICE_LIMIT_BYTES,
            soundMuted = false,
            popupsFarFromBottomRight = true,
            periodCrossings = emptyMap(),
            showReminders = true,
            calendarDayMode = false,
            // Not view state, but as local: what it placed is stripped from the wire too.
            script = org.example.project.scheduler.domain.GeneratedScript.INITIAL,
            notificationLog = emptyList(),
            supabaseUsageLog = emptyList(),
            categoryRuleError = null,
            editRefusal = null,
            recordRewrites = 0,
            histories = histories
                .withCategory(HistoryCategory.WindowNav, SchedulerHistory())
                .withCategory(HistoryCategory.Selection, SchedulerHistory())
                .withoutLocalOnlyUnits(),
        )

    // PRD §8: the task record is NOT part of the history state, so it is stripped from snapshots
    // (capture) and re-attached from the live tasks on restore (applyTree). Undo/Redo therefore
    // never reverts records, even though they live on the Task object.
    /**
     * `side-dev/README.md` § *Restrictive Period*: **every kind of restrictive period a task can be resilient
     * to** — the two the README names first, then the account's own in the order they were defined. The one
     * list the edit window's resilience section, the period editor's kind picker and the clipboard all read,
     * so none of them can offer a kind another does not.
     */
    val allPeriodKinds: List<String>
        get() = PeriodKinds.BUILT_IN + PeriodKinds.BREAK_KINDS + periodKinds.filter { PeriodKinds.isUserDefined(it) }

    /** Those a list offers: the elements of the user's documents and the account's own kinds, not [PeriodKinds.FORMER_KINDS]. */
    val offeredPeriodKinds: List<String>
        get() = allPeriodKinds.filterNot { it in PeriodKinds.FORMER_KINDS }

    /** [screenBreaks] as they are placed: for the account's own goals ([eyeGoals]). What asks for a break reads this. */
    val eyeBreaks: List<org.example.project.scheduler.model.ScreenBreak> by lazy { org.example.project.scheduler.domain.EyeGoals.on(screenBreaks, eyeGoals) }

    /**
     * [periodKindStyles] resolved: every kind's companions (transitively) and drawing — the one reading of both
     * ([PeriodKindConfig]). Built once per state value; a copy builds its own.
     */
    val periodKindConfig: PeriodKindConfig by lazy { PeriodKindConfig(periodKindStyles, periodCombinations) }

    fun captureTree(): TreeSnapshot =
        TreeSnapshot(
            cells = cells,
            lists = lists,
            tasks = tasks.mapValues { (_, task) -> task.copy(record = emptyList()) },
            titleToTaskIds = titleToTaskIds,
            nextTaskCounter = nextTaskCounter,
            nextCellCounter = nextCellCounter,
        )

    fun applyTree(snapshot: TreeSnapshot): SchedulerState =
        keepingRoot(
            copy(
                cells = snapshot.cells,
                lists = snapshot.lists,
                tasks =
                    snapshot.tasks.mapValues { (id, task) ->
                        task.copy(record = tasks[id]?.record ?: emptyList())
                    },
                titleToTaskIds = snapshot.titleToTaskIds,
                nextTaskCounter = snapshot.nextTaskCounter,
                nextCellCounter = snapshot.nextCellCounter,
            ),
        )

    /**
     * The PRD §2 root — the root task and the row the tree is drawn under — survives a whole-tree swap: a
     * snapshot written before it existed (a history unit from an older build, a task tree stored then) would
     * otherwise take both away with it, and nothing would put them back. That is the case the id migration
     * cannot reach on its own: `applyTree` replaces the cells, lists and tasks wholesale, so an undo into
     * pre-upgrade history is the one moment a healed state can go back to an unhealed tree.
     *
     * Conditioned on the receiver having a root cell, which is what keeps it off the drawings that must not
     * grow one: the §4 template's own root list is parentless, so a reduction dispatched in that window
     * never installs a root cell into the template.
     */
    private fun keepingRoot(next: SchedulerState): SchedulerState =
        if (SchedulerDomain.rootCellId(this) == null) next else SchedulerDomain.withRoot(next)

    /** [keepingRoot], for a change applied in place ([TreeDiff.applyTo]) rather than as a whole-tree swap. */
    internal fun keepingRootOf(next: SchedulerState): SchedulerState = keepingRoot(next)

    /**
     * The live tree **with the tasks' records kept** — what a [TaskTreeEntry] stores. [captureTree] strips
     * records because Undo/Redo must never revert them (PRD §8); a stored task tree is the opposite case:
     * it is the only home a record has while its tree is not the active one.
     */
    fun captureTreeWithRecords(): TreeSnapshot =
        TreeSnapshot(
            cells = cells,
            lists = lists,
            tasks = tasks,
            titleToTaskIds = titleToTaskIds,
            nextTaskCounter = nextTaskCounter,
            nextCellCounter = nextCellCounter,
        )

    fun allocateTaskId(): Pair<TaskId, SchedulerState> {
        val id = TaskId("task/user/" + mintedNumber(nextTaskCounter))
        return id to copy(nextTaskCounter = nextTaskCounter + 1)
    }

    /**
     * Take [taskId] out of circulation: a task rebuilt under an id it already had (PRD §13 paste, ADR 0012)
     * is not minted by [allocateTaskId], so the counter has to be walked past its suffix by hand or the very
     * next allocation would hand the same id to a different task. A no-op for an id of another shape.
     */
    fun reserveTaskId(taskId: TaskId): SchedulerState {
        val minted = taskId.value.substringAfterLast('/')
        // Only this device's own numbers come out of its counter ([mintedNumber]).
        if (minted.substringAfter(MINTED_TAG_SEPARATOR, "") != deviceIdTag()) return this
        val suffix = minted.substringBefore(MINTED_TAG_SEPARATOR).toIntOrNull() ?: return this
        return if (suffix < nextTaskCounter) this else copy(nextTaskCounter = suffix + 1)
    }

    fun allocateCellId(listId: CellListId): Pair<CellId, SchedulerState> {
        val id = CellId("cell/${listId.value}/" + mintedNumber(nextCellCounter))
        return id to copy(nextCellCounter = nextCellCounter + 1)
    }

    /**
     * PRD §5: mint the next category id. Like a task id it is never reused — a rule and a task both name a
     * category by id, so handing a fresh category an id a deleted one wore would silently re-attach both.
     */
    fun allocateCategoryId(): Pair<CategoryId, SchedulerState> {
        val id = CategoryId("category/user/" + mintedNumber(nextCategoryCounter))
        return id to copy(nextCategoryCounter = nextCategoryCounter + 1)
    }

    /** The account's category with this id, or null — the one lookup, so nothing scans the list by hand. */
    fun categoryById(id: CategoryId): Category? = categories.firstOrNull { it.id == id }

    fun allocatePanelId(): Pair<String, SchedulerState> {
        val id = "panel/" + mintedNumber(nextPanelCounter)
        return id to copy(nextPanelCounter = nextPanelCounter + 1)
    }

    companion object {
        /** Between a minted number and the device that minted it ([mintedNumber]). */
        const val MINTED_TAG_SEPARATOR: Char = '.'

        /**
         * Sync-and-accounts 2026-11-03: **an id is unique across the account's devices.** Each counter is the device's
         * own, so two devices minting at once handed out the same id, and the merge fused two different tasks (or
         * cells, panels, categories, trees) into one. A synced device tags what it mints with its own id; a build
         * without sync keeps the bare number. Ids minted before stay as they are.
         */
        fun mintedNumber(counter: Int): String = deviceIdTag().let { tag -> if (tag.isEmpty()) "$counter" else "$counter$MINTED_TAG_SEPARATOR$tag" }

        /**
         * The device's tag in the ids it mints: [DEVICE_TAG_LENGTH] base-36 characters hashed from its whole sync id, none
         * without sync. Every synced row carries it, often more than once (a cell id holds its list's), so its length is
         * egress (`server-quota.md`): 2026-11-03 it was the sync id's first 8 hex characters, and the heavy month went over.
         * Four base-36 characters are 1.68 M tags, against 65 536 for four hex ones: two devices of one account share one
         * about once in 840 000 accounts. Ids minted under the old tag keep it; the counters go on, so none is reused.
         */
        fun deviceIdTag(): String {
            val id = SchedulerReducer.deviceId().takeIf { it != SchedulerReducer.LOCAL_DEVICE_ID } ?: return ""
            // FNV-1a, spelled out: the same tag on every platform and every run.
            var hash = 0x811C9DC5.toInt()
            for (c in id) hash = (hash xor c.code) * 0x01000193
            var n = hash.toLong() and 0xFFFFFFFFL
            val out = CharArray(DEVICE_TAG_LENGTH)
            for (i in out.indices) {
                out[i] = "0123456789abcdefghijklmnopqrstuvwxyz"[(n % 36).toInt()]
                n /= 36
            }
            return out.concatToString()
        }

        /** The length of [deviceIdTag]. */
        const val DEVICE_TAG_LENGTH: Int = 4

        /**
         * Cap on [notificationLog]: a **rolling tail** — the app keeps the most RECENT this-many notifications
         * and drops the oldest (see [NotificationLogEntry]). A running view of what the app has lately decided
         * to say, not a frozen audit of the earliest notifications: it was the latter until 2026-09-11, which
         * made the column stop recording for good the moment it filled.
         */
        const val MAX_NOTIFICATION_LOG = 1000

        /**
         * Cap on [supabaseUsageLog]: a **rolling tail** — the app keeps the most RECENT this-many calls and
         * drops the oldest (see [SupabaseUsageEntry]), the same shape as [MAX_NOTIFICATION_LOG]. A running
         * view of ongoing free-plan consumption.
         */
        const val MAX_SUPABASE_USAGE_LOG = 2000

        /** Ensures [nextCellCounter] stays above every numeric suffix already used in persisted cell ids. */
        fun deriveNextCellCounter(cells: Collection<CellId>): Int {
            val maxSuffix =
                cells.maxOfOrNull { id ->
                    id.value.substringAfterLast('/').toIntOrNull() ?: -1
                } ?: -1
            return maxOf(maxSuffix + 1, 1)
        }

        fun empty(): SchedulerState {
            val placeholderId = CellId("cell/root/0")
            val placeholder =
                Cell(
                    id = placeholderId,
                    parentListId = WellKnownIds.ROOT_LIST,
                    taskId = null,
                )
            val rootList =
                CellList(
                    id = WellKnownIds.ROOT_LIST,
                    parentCellId = null,
                    cellIds = listOf(placeholderId),
                )
            // The PRD §2 root task and the root cell are added by [SchedulerDomain.withRoot] rather than
            // spelled out here: it is the same shape an upgraded account is healed into, and one definition
            // of it is what keeps a fresh account and an old one indistinguishable.
            return SchedulerDomain.withRoot(
                SchedulerState(
                    rootListId = WellKnownIds.ROOT_LIST,
                    lists = mapOf(WellKnownIds.ROOT_LIST to rootList),
                    cells = mapOf(placeholderId to placeholder),
                    tasks = emptyMap(),
                    titleToTaskIds = emptyMap(),
                    expanded = emptySet(),
                    selection = SchedulerSelection(),
                    histories = SchedulerHistories(),
                ),
            )
        }
    }
}

/** The key of a window's entry in [SchedulerState.windowSelections]: the window, and the copy (`""`, `"#2"`). */
fun windowSelectionKey(window: HistoryWindow, instance: String = ""): String = window.name + instance

/**
 * How a unit's [HistoryUnit.window] and [HistoryUnit.instance] are stored, in the store's and the server's `window`
 * column: the copy's frame id — `Search`, `Search#2` — or null for a unit that names no window.
 */
fun HistoryUnit.windowColumn(): String? = window?.let { it.name + instance }

/** The copy part of a stored `window` column ([windowColumn]): `"#2"` of `Search#2`, `""` of `Search`. */
fun instanceOfWindowColumn(column: String?): String =
    column?.indexOf('#')?.takeIf { it >= 0 }?.let { column.substring(it) } ?: ""
