package org.example.project.scheduler.domain

import kotlin.concurrent.Volatile
import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.claudelogs.ClaudeLogKind
import org.example.project.claudelogs.ClaudeLogSearch
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.model.TaskRelationKey
import org.example.project.scheduler.state.HistoryUnit
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.NotificationSource
import org.example.project.scheduler.state.ChangedElement
import org.example.project.scheduler.state.changedElements
import org.example.project.scheduler.state.createdElements
import org.example.project.scheduler.state.categoriesGiven
import org.example.project.scheduler.state.windowChanges
import org.example.project.scheduler.persistence.WindowChange
import org.example.project.scheduler.state.configurationChanges
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskTimeRange
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellList
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.model.ChoreRecurrenceUnit
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.planQ
import org.example.project.scheduler.state.defaultSubtreeIsEmpty

/**
 * PRD §7 **Search**: the lateral-menu window that finds a thing of the account by name — a task, a task
 * category, a kind of restrictive period, an alarm, a timer or a reminder — and the one fact about tasks it
 * needed that the app did not keep: **where a task that is in no task tree any more last sat**.
 *
 * ### "In a task tree"
 *
 * The account holds several task trees (the selector's named trees): the live one, whose fields are the
 * state's own, and every other one as a stored snapshot. A task is in a task tree when **any** of them holds
 * it — its title-bearing cell is reachable from that tree's root, the same predicate the live tree's
 * [SchedulerDomain.shortestTaskTreePaths] (and so "go to task") uses. The active
 * tree's stored entry is stale by design and is never read: the live fields stand for it.
 *
 * ### Paths
 *
 * A path is the titles from the tree's root down to the task's **parent** — the task's own title is the row's
 * first section, so repeating it would spend the width the two sections compete for. The root segment is the
 * **tree's name** (the live tree's when it has one, else the root task's own title): with several trees, a
 * path has to say which one it runs through.
 */
/**
 * PRD §8: **the order the calendar's hover bubble names what is under the cursor in**, top to bottom —
 * `reminder > alarm/timer ring > task = break > a period > a layer`. Equal ranks are deliberate ties.
 *
 * ONE declaration, read by the bubble itself (`CalendarBubbleSection.Kind.rank`), by the placement of the
 * calendar's texts (which of two wanting the same point keeps it) and by the Search window's "calendar bubble
 * order" sort ([SearchDomain.SortKey.CalendarBubble]) — three readers that must never disagree.
 */
object CalendarBubbleRank {
    const val REMINDER: Int = 0
    const val RING: Int = 1
    const val TASK: Int = 2
    const val BREAK: Int = 2
    const val PERIOD: Int = 3
    const val LAYER: Int = 4

    /** The rank of a period of [kind]: a screen break's, a layer's, or any other period's. */
    fun ofPeriodKind(kind: String): Int =
        when (kind) {
            in PeriodKinds.BREAK_KINDS -> BREAK
            in PeriodKinds.LAYER_KINDS, in PeriodKinds.DERIVED_KINDS -> LAYER
            else -> PERIOD
        }

    /** The rank of a Search row of [kind] ([id]: a period row's kind); null = never in the bubble. */
    fun of(kind: SearchDomain.Kind, id: String?): Int? =
        when (kind) {
            SearchDomain.Kind.Reminder -> REMINDER
            SearchDomain.Kind.Alarm, SearchDomain.Kind.Timer -> RING
            SearchDomain.Kind.Task -> TASK
            SearchDomain.Kind.RestrictivePeriod -> ofPeriodKind(id.orEmpty())
            else -> null
        }
}

object SearchDomain {

    /**
     * The drop-down of the configuration section, in the order the user listed it. Each kind carries a check
     * box there: the search looks for every checked kind at once ([results]).
     */
    enum class Kind(val label: String, plural: String? = null) {
        Task("task"),
        /** A label and nothing else. Any element can be in a category list (user 2027-01-01): this type is for what need be no other thing. */
        Category("category", "categories"),
        RestrictivePeriod("restrictive period"),
        Alarm("alarm"),
        Timer("timer"),
        Chrono("chrono"),

        /** User rule 2026-10-03: a quota ([org.example.project.scheduler.model.QuotaEntry]). */
        Quota("quota"),
        Reminder("reminder"),

        /**
         * User rule 2026-10-05: one **blue outlined block** of the calendar ([CalendarBlock]) — what a hand placed there:
         * a task panel, a period, a reminder tag, a ring moved on the calendar. Listed by the element it is a block of
         * ([Filters.blocksOf], [blocksSearchConfig]); opening one opens what is on the calendar there.
         */
        CalendarBlock("calendar block"),

        /**
         * User rule 2026-11-12: **the calendar** — one element ([CALENDAR_ID]) whose actions are the calendar itself
         * ([AddedAction.CalendarGrid]), its day selector and the options of its view. There is no calendar window any
         * more: a Search window holding this element shows the calendar in its actions section, each window its own
         * view of it (the day it was taken to, its display, its locks — [Config.calendarDay], [Config.calendarDayMode]).
         */
        Calendar("calendar"),
        HistoryUnit("history unit"),

        /**
         * A notification the app posted — written, spoken or both ([org.example.project.scheduler.state.NotificationLogEntry],
         * the History window's own log). Listed for the window the app opens when one fires while the app is not in
         * focus (user rule 2026-10-04, [notificationsConfig]); read-only, like a history unit.
         */
        Notification("notification"),
        TaskRelation("task relation"),
        Shortcut("keyboard shortcut"),

        /**
         * A setting of the app itself (user spec 2026-10-02): one row per [AppSettingEntry] — "Sound setting" is the
         * first — whose actions on the added elements are the setting's controls (the global volume slider).
         */
        AppSetting("app setting"),

        /** User rule 2026-11-01: a workplace setup ([org.example.project.scheduler.domain.WorkplaceSetup]). */
        WorkplaceSetup("workplace setup"),

        /**
         * User rule 2026-11-19: an **md element** ([org.example.project.scheduler.domain.MdElement]) — a markdown text,
         * associated with the elements it is about, searched in its whole text.
         */
        Md("md element"),

        /** User 2027-01-01: an audio saved from YouTube, cut at its start and its end ([AudioElement]). */
        Audio("audio"),

        /** User 2027-01-01: a playlist of audios ([PlaylistElement]), started by its Play action alone. */
        Playlist("playlist"),

        /**
         * User rule 2026-11-19: a **presence ratio target evolution** ([org.example.project.scheduler.domain.PresenceEvolution]):
         * the tasks it is given to, what it is relative to, its periods and its formula. Edited from the actions of the tasks
         * it involves ("Presence ratio target").
         */
        PresenceEvolution("presence ratio target evolution"),

        /**
         * User rule 2026-11-20 (*"The minimum time target evolution action should be the same thing"*): a **minimum length
         * target evolution** — the same element ([org.example.project.scheduler.domain.PresenceEvolution], its target
         * [org.example.project.scheduler.domain.EvolutionTarget.Minimum]), edited from the "Minimum length target" action.
         */
        MinimumEvolution("minimum length target evolution"),

        /**
         * A window of the app, open or not ([WindowEntry]): what the rows name is not in the account's state but
         * in `App`'s windows, which hands the list in ([results]'s `windows`).
         */
        Window("window"),

        /**
         * The Claude Code logs page (`OmniPage.ClaudeLogs`, user rule 2026-10-18): a prompt the user typed, an answer
         * and a reasoning chain of Claude Code's session logs. Like a window, what the rows name is not in the
         * account's state: `App` reads the logs and hands them in ([ClaudeLogCatalog], [results]'s `claudeLogs`).
         * Read-only: the actions show each one's content ([AddedAction.PromptText]…).
         */
        ClaudePrompt("prompt"),
        ClaudeAnswer("answer"),
        ClaudeReasoning("reasoning chain"),

        /**
         * User rule 2026-11-11: **a search configuration** ([Setting]) — what the configurations tree lists. The tree a
         * Search window's arrow opens is itself a search over search configurations, so the arrow in ITS bar opens the
         * configuration of that search, whose type is this one alone ([CONFIGURATION_SEARCH]): *"this is the search
         * configuration of the search configuration of the default search window"*.
         */
        SearchConfiguration("search configuration"),

        /**
         * User rule 2026-11-25: **a context** — a place of the app that shows rows, with the default configuration it opens
         * with ([ContextDomain]): the code's, or the user's ([ContextDefault]). What a search configuration's "State in each
         * context" groups and opens a window of.
         */
        Context("context"),

        /**
         * User rule 2026-11-12: *"All the drop-down menus of the app must be Search windows as well."* **An option of a
         * drop-down** — what the field it opens from lists ([optionResults]); no element of the account, so a search of
         * the kind elsewhere lists none. With check boxes, the list starts with "Select all" ([SELECT_ALL_OPTION]).
         */
        Option("option"),

        /**
         * User 2026-12-09 (docs/general/window_row.md: *"the state of the search configuration row defines the search configuration"*):
         * **an item of a left-side menu** — a window's button, a folder, a control the user put there. Not in the account's
         * state but in the menu `App` keeps (`CustomMenuButtons`), so a search of the kind lists the items "In the left-side
         * menu of" names ([Filters.menuOf]), as "Added in window" lists a window's added elements. Before, the items were
         * handed to the menu's window as options by their titles under "Types: option", which said nothing true of them.
         */
        MenuItem("left-side menu item"),

        /**
         * User rule 2026-11-13: **an integer** — what a search configuration holding a number lists to pick it from (the
         * parent distance, [integerResults]): "1", "2", "3"… with no end. Like an option, the field it opens from gives
         * the rows; the account holds none.
         */
        Integer("integer"),

        /**
         * User rule 2026-11-12: *"The action section is a Search window (hiding its header and its own action and added
         * elements list sections)."* **A row of the actions section** — a group of the added elements or one action over
         * them ([actionListRows]); what the section gives its Search window, none in the account.
         */
        Action("action"),

        /**
         * User rule 2026-12-01 (*"proper tree architectures … for a new user to easily and rapidly get to the element they
         * want"*): **a type, as a node of a tree to navigate** ([navigationTreeOf]) — "Alarms", holding the "New alarm"
         * row and the alarms the list keeps. No element of the account: only a list laid out as a tree gives them, and a
         * search of the kind elsewhere lists none. Its id is the name of the kind it holds.
         */
        Type("type"),

        /**
         * User 2026-12-16 (*"in the timeline, there are intervals of elements, so there are infinite sub intervals of those
         * elements"*): **an interval an element holds on the timeline** ([ElementIntervals]) — its stretches, and every
         * sub-interval of them: a list of them has no end, but where "Not included in others" keeps the stretches alone.
         */
        Interval("interval of an element", "intervals of elements"),

        /** User 2026-12-16: **an instant an interval of an element starts or ends at** ([ElementIntervals.endlessBounds]). */
        IntervalBound("bound of an interval", "bounds of intervals"),

        /**
         * One CREATION row per kind of element the user can make ([CREATABLE]): opening it makes a new one, as that
         * kind's own "+ New …" does, and opens its window (user spec 2026-09-26). History units and task relations
         * are not made by the user, so they have none. A new keyboard shortcut is a chord for a window (user rule
         * 2026-10-12, [WindowEntry.mapping]).
         */
        Creation("creation"),
        ;

        /** What several of the kind are called — a Search window's title says it ([windowTitle]). */
        val plural: String = plural ?: (label + "s")
    }

    /**
     * The kinds a [Kind.Creation] row exists for, in the drop-down's order. A new [Kind.Window] is a Search window
     * listing the window TYPES ([WindowDuplicates.Hidden]).
     */
    val CREATABLE: List<Kind> =
        listOf(
            Kind.Task, Kind.Category, Kind.RestrictivePeriod, Kind.Alarm, Kind.Timer, Kind.Chrono, Kind.Quota, Kind.Reminder,
            Kind.Window, Kind.Shortcut, Kind.WorkplaceSetup, Kind.Md, Kind.Audio, Kind.Playlist,
        )

    /**
     * The feature page a Search window belongs to ([Config.page]): blank for the Task Scheduler's, this for the Claude
     * Code logs page's — `OmniPage`'s name, which the scheduler's domain does not see.
     */
    const val CLAUDE_LOGS_PAGE: String = "ClaudeLogs"

    /** The feature page of the app's settings (user rule 2026-11-01). */
    const val SETTINGS_PAGE: String = "AppSettings"

    /** The kinds of the Claude Code logs, in the drop-down's order. */
    val CLAUDE_KINDS: List<Kind> = listOf(Kind.ClaudePrompt, Kind.ClaudeAnswer, Kind.ClaudeReasoning)

    /** The id of the "Select all" row of a drop-down whose options have check boxes ([optionResults]). */
    const val SELECT_ALL_OPTION: String = "select-all"

    /** The id of the row that makes what the bar names ([optionResults]'s `creates`). */
    const val CREATE_OPTION: String = "create"

    /**
     * User rule 2026-11-12: **the rows of a drop-down's Search window** — its [options] (id and name, in the drop-down's
     * order) that answer [query], and, where they have check boxes ([checked] not null), first, the element **"Select
     * all"**: *"when clicked selects all the elements of the same list that have a check box"* — those listed. Once they
     * all are, it reads "Deselect all" ([selectAllApplied]).
     */
    fun optionResults(
        options: List<Pair<String, String>>,
        query: String,
        checked: Set<String>?,
        /** Whether a name the bar holds and no option has is offered as a row that makes it ([CREATE_OPTION]). */
        creates: Boolean = false,
    ): List<ItemResult> {
        val listed = options.filter { (_, name) -> query.isBlank() || matchRank(name, query) != null }
        val typed = query.trim()
        val create =
            listOfNotNull(
                ItemResult(Kind.Option, CREATE_OPTION, "create “$typed”", "")
                    .takeIf { creates && typed.isNotEmpty() && options.none { it.second.equals(typed, ignoreCase = true) } },
            )
        // User rule 2026-11-25: the creation row at the very top of the list, as in every Search window.
        val rows = listed.map { (id, name) -> ItemResult(Kind.Option, id, name, "") }
        if (checked == null || listed.isEmpty()) return create + rows
        val all = listed.all { it.first in checked }
        return create + listOf(ItemResult(Kind.Option, SELECT_ALL_OPTION, if (all) "Deselect all" else "Select all", "")) + rows
    }

    /** What "Select all" leaves checked: every [listed] option, or none of them once they all were. */
    fun selectAllApplied(checked: Set<String>, listed: List<String>): Set<String> =
        if (checked.containsAll(listed)) checked - listed.toSet() else checked + listed

    /** The id of the first row of an integer list: the highest value that means something ([integerResults]). */
    const val HIGHEST_INTEGER: String = "highest"

    /**
     * User rule 2026-11-13: **the rows of a list of integers** ([Kind.Integer]) — first [highestLabel] with the highest
     * value that means something (*"highest parent distance (5)"*, [HIGHEST_INTEGER]), then "1", "2", "3"… The list has
     * no end: [count] is how many integers are given now, more being asked as the last ones come in view. [query] keeps
     * the integers whose digits hold it (and the first row while its text does).
     */
    fun integerResults(highestLabel: String, highest: Int, count: Int, query: String = ""): List<ItemResult> {
        val needle = query.trim()
        val first = ItemResult(Kind.Integer, HIGHEST_INTEGER, "$highestLabel ($highest)", "")
        val head = listOfNotNull(first.takeIf { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) })
        if (needle.isNotEmpty() && needle.any { !it.isDigit() }) return head
        return head + generateSequence(1) { it + 1 }
            .filter { needle.isEmpty() || needle in it.toString() }
            .take(count.coerceAtLeast(0))
            .map { ItemResult(Kind.Integer, it.toString(), it.toString(), "") }
    }

    /**
     * The integer list's Search window as it opens ([integerResults]): its rows are "Entries of its field"'s answer
     * ([Filters.optionsOf]), no type set (user 2026-12-09).
     */
    val INTEGER_SEARCH: Config by lazy { Config(kinds = Kind.entries.toSet(), filters = Filters(optionsOf = OPTIONS_OF_CALLER)) }

    /** Whether [kind]'s rows are given by the field the list opens from, a click picking one: an option, an integer. */
    fun isPickedRow(kind: Kind): Boolean = kind == Kind.Option || kind == Kind.Integer

    /**
     * The drop-down's Search window as it is kept: its bar empty, the order its entries were given in. User 2026-12-09
     * (docs/general/window_row.md: *"The caller defines the search configuration of the window it summons"*): its rows are "Entries of
     * its field"'s answer ([Filters.optionsOf]) — the field that opened it gives them at each opening — and no type is
     * set: "Types: option" said nothing true of a menu of tasks or windows.
     */
    val OPTION_SEARCH: Config by lazy { Config(kinds = Kind.entries.toSet(), separators = true, filters = Filters(optionsOf = OPTIONS_OF_CALLER)) }

    /** "Entries of its field: the field that opened it" ([Filters.optionsOf]). */
    const val OPTIONS_OF_CALLER: String = "caller"

    /** The types an older build kept a list of given entries under — its stored configuration says no more of it. */
    private val LEGACY_ENTRY_KINDS: Set<Set<String>> = setOf(setOf("Option"), setOf("Integer"), setOf("Md", "Creation"))

    /** Of those, the ones that set a type only to say the rows were given ("option", "integer"). */
    private val LEGACY_TYPE_ONLY: Set<Set<String>> = setOf(setOf("Option"), setOf("Integer"))


    /** The md link picker lists md elements and its separate creation command. */
    val MD_LINK_SEARCH: Config by lazy { Config(kinds = setOf(Kind.Md, Kind.Creation), separators = true, filters = Filters(optionsOf = OPTIONS_OF_CALLER)) }

    /** The window's search bar among its pinned rows ([Config.pinned]). */
    const val PINNED_SEARCH_BAR: String = "bar"

    /** What a window pins by default: its search bar's row (docs/general/window_row.md). */
    val DEFAULT_PINNED: List<String> = listOf(PINNED_SEARCH_BAR)

    /**
     * User 2026-12-09 (*"there should be an action to define if an action row should be pinned by default when the added
     * elements list check a condition, and unpinned when not. For example, by default, when the added elements list is
     * empty and the user clicks on an md row in the search result section, the action section has the text row
     * pinned"*): **the action [action] is pinned in the actions section while the added elements are [count] of them
     * ([count] null: any number), every one a [kind]** ([Config.pinWhen], [withConditionalPins]).
     */
    data class PinWhen(val action: AddedAction, val kind: Kind, val count: Int? = 1) {
        /** Whether [added] — the added elements as the window shows them, the selected rows among them — answer it. */
        fun holds(added: List<Result>): Boolean =
            added.isNotEmpty() && (count == null || added.size == count) && added.all { it.kind == kind }
    }

    /** What every context pins by default: an md element alone, its text ([Setting.PinWhen]). */
    val DEFAULT_PIN_WHEN: List<PinWhen> = listOf(PinWhen(AddedAction.MdText, Kind.Md, 1))

    /** "In the left-side menu of: this page" ([Filters.menuOf]): the menu of the page the window stands on. */
    const val MENU_OF_THIS_PAGE: String = "this"

    /** The left-side menu's page selector, as a row of the menu ([Kind.MenuItem]). */
    const val PAGE_SELECTOR_ITEM: String = "page-selector"

    /** The page selector's key among the menu's pinned rows ([Config.pinned]). */
    val PAGE_SELECTOR_KEY: String = Kind.MenuItem.name + "/" + PAGE_SELECTOR_ITEM

    /**
     * The settings that are about the search bar's text — the text, where it is looked for and how it is matched — which
     * start at one row together ([fromRowOf] of [Setting.SearchText]).
     */
    private val BAR_SETTINGS: Set<Setting> by lazy {
        setOf(Setting.SearchText, Setting.MatchCase, Setting.WholeWord, Setting.Regex, Setting.SearchBars) + WHERE_SETTINGS
    }

    /**
     * User 2026-12-09 (*"Types: … should be something like 'Types from row [2]: [type]'"*): **the row of the list [setting]
     * starts at** — what [Config.filtersFrom] says, else the first row after the pinned ones ([Config.pinned]). The search
     * bar's settings start where the search text does.
     */
    fun fromRowOf(config: Config, setting: Setting): Int {
        val own = if (setting in BAR_SETTINGS) Setting.SearchText else setting
        return config.filtersFrom[own] ?: (config.pinned.size + 1)
    }

    /** [config] with [setting] starting at [row] — the first row after the pinned ones being no news, so not kept. */
    fun withFromRow(config: Config, setting: Setting, row: Int): Config {
        val own = if (setting in BAR_SETTINGS) Setting.SearchText else setting
        val at = row.coerceAtLeast(1)
        return config.copy(filtersFrom = if (at == config.pinned.size + 1) config.filtersFrom - own else config.filtersFrom + (own to at))
    }

    /**
     * Whether [setting]'s editor says the row it starts at ([fromRowOf]): the types and the search text (for every setting
     * of the bar) — what the user asked (2026-12-09: *"Types from row [2]: [type]"*). Every other filter starts after the
     * pinned rows (its own row, if a stored configuration says one, still read by [pinnedRows]); its control keeps the
     * width of the row (the week's days fill it, `SettingRowHeightTest`).
     */
    fun startsAtARow(setting: Setting): Boolean = setting == Setting.Types || setting == Setting.SearchText

    /** What a pinned row is called where the user turns it on or off ([Setting.PinnedRows]). */
    fun pinnedRowLabel(key: String): String =
        when (key) {
            PINNED_SEARCH_BAR -> "search bar"
            PAGE_SELECTOR_KEY -> "page selector"
            else -> key.substringAfter('/')
        }

    /** Whether [config] has its search bar's row ([PINNED_SEARCH_BAR]). */
    fun hasBarRow(config: Config): Boolean = PINNED_SEARCH_BAR in config.pinned

    /**
     * **The pinned rows [config] keeps, in their order** ([Config.pinned]): [rowOf] gives the row of a key (null: none to
     * show, the bar's included — it is drawn as the window's bar). A pinned row at row N is kept by every filter starting
     * at or above N ([fromRowOf]) — and by no other: by default none, so a filter never takes a pinned row away.
     */
    fun pinnedRows(
        state: SchedulerState,
        config: Config,
        rowOf: (String) -> Result?,
        /** How the bar's text matches a pinned row: by its name, unless its own answer says more (the page selector). */
        barMatches: (Result, String) -> Boolean = { row, query -> query.isBlank() || matchRank(row.name, query) != null },
    ): List<Result> =
        config.pinned.withIndex().mapNotNull { (i, key) ->
            val row = rowOf(key) ?: return@mapNotNull null
            val at = i + 1
            val types = fromRowOf(config, Setting.Types) <= at
            val bar = fromRowOf(config, Setting.SearchText) <= at
            val filters = Setting.entries.filter { config.filters.isOn(it) && it !in BAR_SETTINGS && fromRowOf(config, it) <= at }
            val kept = (!types || row.kind in config.searchedKinds) &&
                (!bar || barMatches(row, config.query)) &&
                (filters.isEmpty() || results(state, setOf(row.kind), "", { emptyMap() }, filtersOnly(config.filters, filters), DEFAULT_SORTS, given = listOf(row)).isNotEmpty())
            row.takeIf { kept }
        }

    /** The keys of [config]'s pinned rows other than the bar: never listed again among the rows below them. */
    fun pinnedKeys(config: Config): Set<String> = config.pinned.filterTo(HashSet()) { it != PINNED_SEARCH_BAR }

    /**
     * [filters] with only [kept] of its filters on, every other back to "any" ([Filters]' defaults) — what a pinned row is
     * asked of ([pinnedRows]).
     */
    fun filtersOnly(filters: Filters, kept: Collection<Setting>): Filters =
        Setting.entries.filter { filters.isOn(it) && it !in kept }.fold(filters) { f, setting -> f.without(setting) }

    /**
     * User 2026-12-09: **which of the entries the field that opened a window gives ([given]) its configuration keeps**, by
     * key — "Entries of its field" ([Filters.optionsOf]) lists them, through [results] like any filter's answer, and the
     * rest of the configuration narrows them (its types, its filters, its excluded elements). The bar is left to the list's
     * own finder (a drop-down by its options), keeping the order they were given. None while the filter is off.
     */
    fun entriesKept(state: SchedulerState, config: Config, given: List<Result>): Set<String> =
        if (given.isEmpty() || config.filters.optionsOf == null) emptySet()
        else results(state, config.searchedKinds, "", { emptyMap() }, config.filters, DEFAULT_SORTS, optionsOf = { given }).mapTo(HashSet(), ::keyOf)

    /**
     * An option as an element of a list: by its name, what the user sees of it — the ids are the caller's own (a menu's
     * place of an entry), and change with the entries listed.
     */
    fun optionKey(name: String): String = Kind.Option.name + "/" + name

    /**
     * User rule 2026-11-21: **the caller of a field's window** ([Config.addedFor]) — the elements of the group of the
     * actions section the field stands in, by their keys, in any order: the field in the group of E1 and E2 is one caller,
     * the same field once E3 joins the group another.
     */
    fun fieldCallerOf(memberKeys: Collection<String>): String = memberKeys.distinct().sorted().joinToString(",")

    /**
     * User rule 2026-11-21: **the callers a window's added elements [added] make** ([fieldCallerOf]) — the element sets of
     * the groups of its actions section ([actionGroups]): every element, the elements of each kind (a creation row
     * counting as its kind), each element alone, and each kind's creation row (its default configuration's group).
     */
    fun callersOf(added: List<String>): Set<String> {
        if (added.isEmpty()) return emptySet()
        fun kindOf(key: String): String = key.substringBefore('/').let { if (it == Kind.Creation.name) key.substringAfter('/') else it }
        val out = HashSet<String>()
        out += fieldCallerOf(added)
        added.groupBy(::kindOf).forEach { (kind, keys) ->
            out += fieldCallerOf(keys)
            out += fieldCallerOf(listOf(Kind.Creation.name + "/" + kind))
        }
        added.forEach { out += fieldCallerOf(listOf(it)) }
        return out
    }

    /**
     * The window a field's window [key] (an id in [Config.inside]) stands in, by its id there ("" for the window holding
     * [Config.inside]) — for a field of an actions section alone (`…/actions/field:…`, a context's `…/actions/actions/field:…`);
     * null for any other.
     */
    private fun fieldOwnerOf(key: String): String? {
        val at = key.lastIndexOf("/field:")
        if (at < 0) return null
        var section = key.substring(0, at)
        if (!section.endsWith("/actions")) return null
        // A context of an action is drawn by the section's own section (`…/actions/actions`), over the same group.
        while (section.endsWith("/actions")) section = section.removeSuffix("/actions")
        return section
    }

    /**
     * User rule 2026-11-21 (anomaly: *"I add a task in the added elements list of the window A, add an element in the
     * added elements list in the window B from the 'presence ratio target evolutions' field, remove the task from A, add
     * it again, re-open B, and find the same element"*): **a field's window is lost with its caller** — every window of a
     * field (and every one opened inside it) whose group ([Config.addedFor]) is no longer one of the window it stands in
     * ([callersOf]) is dropped from [config]'s [Config.inside], as the window changes: the field of the group E1, E2 no
     * longer exists once E3 joins or E1 leaves, and the group made again is another caller. What the window held before
     * is its History Unit's: Ctrl+Z brings it back.
     */
    fun withLostCallersDropped(config: Config): Config {
        if (config.inside.isEmpty()) return config
        val decoded = config.inside.mapValues { (_, text) -> Config.decode(text) }
        val gone = decoded.filter { (key, inner) ->
            // "": a field whose added elements are its caller's own state (`PopupSearchField`'s `caller`), never lost.
            val caller = inner?.addedFor?.takeIf { it.isNotEmpty() } ?: return@filter false
            val owner = fieldOwnerOf(key) ?: return@filter false
            // A window holding what it opens with is not kept: what it lists is not known here, so nothing is judged.
            val ownerAdded = if (owner.isEmpty()) config.added else decoded[owner]?.added ?: return@filter false
            caller !in callersOf(ownerAdded)
        }.keys
        if (gone.isEmpty()) return config
        return config.copy(inside = config.inside.filterKeys { key -> gone.none { key == it || key.startsWith("$it/") || key.startsWith(it + "▾") } })
    }

    /**
     * User rule 2026-11-27: *"The added elements list, the position of the section separators, whether the
     * header/search/actions/added elements list is shown or not etc... is preserved if the caller is the same."* **What a
     * field's window opens with**: opened again by the [caller] it was last opened by ([sameFieldCaller]), it is
     * [current] as it was left, what its bar holds ([query]) put in; by another, what it opens with by default ([opened]).
     * (2026-11-21 kept its added elements alone; a configuration that says no caller — written before 2026-11-27 with
     * nothing added, or before 2026-11-21 — keeps those, the rest its default.) Its parts ([sameFieldCaller]'s answer)
     * and what was opened inside it are the field's to keep or drop: a window opened inside it was closed with it.
     */
    fun fieldWindowReopened(current: Config, opened: Config, caller: String, query: String): Config {
        if (sameFieldCaller(current, caller)) return current.copy(query = query)
        val added = if (current.addedFor == null) current.added else opened.added
        return opened.copy(query = query, added = added, addedFor = caller)
    }

    /** Whether the field's window [current] was last opened by [caller] ([Config.addedFor]): it comes back as it was left. */
    fun sameFieldCaller(current: Config, caller: String): Boolean = current.addedFor == caller

    /**
     * User rule 2026-11-27: *"The caller is not the same if it is in a window that got closed."* **Whether [key], an id in
     * [Config.inside] (or of a Search window's kept parts), is a pop-up opened inside the window, or anything inside
     * one**: a field's window (`/field:`), a drop-down's list (`/list:`), a ▾ window. Its sections (`/actions`) are the
     * window's own.
     */
    fun isPopupInside(key: String): Boolean = "/field:" in key || "/list:" in key || "▾" in key

    /** [config] closed: every pop-up opened inside it forgotten ([isPopupInside]), opened again by no caller it had. */
    fun withPopupsClosed(config: Config): Config =
        if (config.inside.keys.none(::isPopupInside)) config else config.copy(inside = config.inside.filterKeys { !isPopupInside(it) })

    /** The kinds of the settings page: the app's settings, whose actions are their controls ([AppSettingEntry]). */
    val SETTINGS_KINDS: List<Kind> = listOf(Kind.AppSetting, Kind.WorkplaceSetup)

    /**
     * **The feature pages, the one statement of them**: [id] is what a Search window's configuration and the lateral
     * menu's rows say ([Config.page]), [label] what the page selector and every other list of them read, [kinds] the
     * elements that belong to it. The Task Scheduler's are all but the logs' and the settings page's (user rule
     * 2026-11-04: *"'only this page's types' should not allow the settings element type except in the Settings page"*;
     * a setting was the Task Scheduler's too until then).
     */
    data class FeaturePage(val id: String, val label: String, val kinds: List<Kind>)

    val FEATURE_PAGES: List<FeaturePage> by lazy {
        listOf(
            FeaturePage("", "Task Scheduler", Kind.entries - CLAUDE_KINDS.toSet() - SETTINGS_KINDS.toSet()),
            FeaturePage(CLAUDE_LOGS_PAGE, "Claude Code logs", CLAUDE_KINDS),
            FeaturePage(SETTINGS_PAGE, "Settings", SETTINGS_KINDS),
        )
    }

    /** The kinds of the pages [pages], in the drop-down's order. */
    fun kindsOfPages(pages: Set<String>): List<Kind> {
        val kinds = FEATURE_PAGES.filter { it.id in pages }.flatMapTo(HashSet()) { it.kinds }
        return Kind.entries.filter { it in kinds }
    }

    /**
     * What a Search window opens with on [page] when nothing says otherwise — the global Search button's, user rule
     * 2026-10-18: **every search configuration off on every page** (user rule 2026-11-26, [clearedConfig]) — every kind of
     * the app, the default sorting; the page is only where the window stands.
     */
    fun pageDefaultConfig(page: String): Config = contextDefault(PAGE_SEARCH_CONTEXT).copy(page = page)

    /** The configuration a Search window of the Claude Code logs page opens with: every kind of the logs, newest first. */
    fun claudeLogsConfig(): Config = contextDefault(CLAUDE_LOGS_CONTEXT)

    /**
     * User rule 2026-11-27 (*"Make sure any list in the app is the result of search configuration elements set to off or
     * on in each context … Only their default contexts-states pairs are built in"*): **the contexts a window or a field is
     * opened in, each with the configuration the code gives it** — the one place those defaults are written. A builder
     * below starts from its context's and adds only what the opening says (the instant, the elements, the period);
     * [ContextDomain.opened] puts the account's own default under it when the window opens. Listed with the other
     * contexts ([ContextDomain.CONTEXTS]).
     */
    val WINDOW_CONTEXTS: List<Triple<String, String, Config>> by lazy {
        fun c(id: String, title: String, config: Config) = Triple(id, title, config.copy(context = id))
        // User 2026-12-05 (*"see the default search configuration of every contexts and see if they are adequate"*): where
        // a window is opened to change what it lists, the group of what is clicked opens at once ([Config.actionsExpanded]):
        // one closed row, "Task: Dentist ▸", was a click for nothing before every setting. Not the fields and pickers, whose
        // actions nobody comes for.
        val notifications = Config(
            actionsExpanded = true,
            kinds = setOf(Kind.Notification),
            // The newest first: the one that has just fired is the one the window was opened for.
            sorts = listOf(SortMethod(Kind.Notification, SortKey.NotificationDate, descending = true)),
        )
        listOf(
            // User rule 2026-11-26: every search configuration off ("I want every search configuration off for the default
            // 'Search button' in all feature pages") — no tree, nothing expanded, though it lists every type flat.
            c(PAGE_SEARCH_CONTEXT, "default of a page's Search button", Config(kinds = Kind.entries.toSet())),
            c(CLAUDE_LOGS_CONTEXT, "default of a Claude Code logs window", Config(kinds = CLAUDE_KINDS.toSet(), page = CLAUDE_LOGS_PAGE, sorts = CLAUDE_SORTS, pageTypesOnly = true, actionsExpanded = true)),
            c(RESILIENCE_CONTEXT, "default of a period's resilience window", Config(kinds = setOf(Kind.Task), filters = Filters(taskSchedulable = Tri.Yes), actionQuery = RESILIENCE_ACTION_QUERY)),
            c(ROOT_CONTEXT, "default of the root task's window", Config(
                kinds = emptySet(),
                filters = Filters(includedElements = setOf(taskKey(org.example.project.scheduler.model.WellKnownIds.ROOT_TASK))),
                buttonFollowsExpansion = true,
            )),
            c(LIFE_CONTEXT, "default of the Life context window", Config(kinds = setOf(Kind.Md), categoryTree = true)),
            c(MD_CONTEXT, "default of an md element's window", Config(kinds = emptySet())),
            c(ELEMENT_CONTEXT, "default of an element's own window", Config(actionsExpanded = true)),
            c(KIND_CONTEXT, "default of every element of a type", Config(actionsExpanded = true)),
            c(NOTIFICATIONS_CONTEXT, "default of the notifications window", notifications),
            c(CALENDAR_CONTEXT, "default of a calendar window", calendarWindowConfig(Config(kinds = setOf(Kind.Calendar)))),
            c(WINDOW_TYPES_CONTEXT, "default of the window types", Config(kinds = setOf(Kind.Window), filters = Filters(windowDuplicates = WindowDuplicates.Hidden))),
            c(PRESENCE_EVOLUTIONS_CONTEXT, "default of a task's presence evolutions field", evolutionsFieldDefault(EvolutionTarget.Presence)),
            c(MINIMUM_EVOLUTIONS_CONTEXT, "default of a task's minimum evolutions field", evolutionsFieldDefault(EvolutionTarget.Minimum)),
            c(CONTEXTS_CONTEXT, "default of a list of contexts", Config(kinds = setOf(Kind.Context))),
            c(CONTEXT_FIELD_CONTEXT, "default of a pair's context field", Config(kinds = CONTEXT_KINDS)),
            c(ELEMENT_SELECTOR_CONTEXT, "default of an action's \"elements\" field", Config(kinds = CONTEXT_KINDS)),
            c(ADD_PARENT_CONTEXT, "default of \"add a parent\"", Config(kinds = setOf(Kind.Task), sorts = PICKER_SORTS, sortFollowsDefault = false)),
            c(PARENTS_LIST_CONTEXT, "default of a list of parents", Config(dropButtons = true, kinds = ElementTree.PARENT_KINDS.toSet(), pageTypesOnly = false)),
            c(CALENDAR_ADD_CONTEXT, "default of the calendar's \"add…\"", Config(
                kinds = CALENDAR_ADD_KINDS,
                filters = Filters(calendarAddOn = true),
                // User rule 2026-10-11: what "add…" is for comes first among the actions.
                actionSearch = CALENDAR_ADD_ACTION_SEARCH,
                // User rule 2026-12-01: a new user walks to what they add — the task trees, then a node per type
                // ([navigationTreeOf]); typing lists every row flat.
                navigationTree = true,
                // User 2026-12-05 (*"a search configuration on this context is by default on, which makes every click on an
                // element of A add it to the added elements list of A, and expand the elements in the action section of A
                // to show the calendar actions directly"*): a click adds, and "Add to the calendar" is pinned wherever it
                // stands — in the group of the most added rows ([ANY_GROUP_PIN]).
                clickAdds = true,
                pinnedActionRow = actionPin(AddedAction.PlaceOnCalendar),
            )),
            c(CALENDAR_AT_CONTEXT, "default of the calendar's \"edit…\"", Config(
                kinds = CALENDAR_AT_KINDS,
                filters = Filters(calendarAtOn = true),
                sorts = withCalendarBubbleSort(DEFAULT_SORTS),
                // User 2026-12-05: what is clicked here is edited where it stands — its blocks at the right-click, opened at
                // once with the group above them (its name, its settings), as "add…" opens "Add to the calendar".
                pinnedActionRow = actionPin(AddedAction.CalendarBlocks),
                actionsExpanded = true,
            )),
            c(CONFIGURATION_TREE_CONTEXT, "default of the configurations tree (the down arrow)", Config(
                kinds = setOf(Kind.SearchConfiguration),
                sorts = TREE_ORDER_SORTS,
                // User 2026-11-28 (*"The flat list after the tree structure was to enable the user to find any search
                // configuration by its title with the search bar"*): a new user types their own words ("sunday", "check
                // box"), not only the row's title: a row answers by its name and the buttons drawn in it ("Su", said
                // "sunday"); a category by its children's names. Not their info bubbles: measured, "checked" then
                // answered 42 rows ("the days checked"…) and put "Dated on" above "Checked on".
                filters = Filters(
                    searchChildren = true, childDistance = CHILD_DISTANCE_ANY,
                    searchIn = setOf(SearchField.Name, SearchField.Buttons),
                    // User 2026-12-18 (docs/general/window_row.md: the caller defines the search configuration of the window it
                    // summons): what the ▾ lists is "Children of" the tree's root, a configuration of it like any — a
                    // category's pop-up is given its category instead ([underTreeNode]).
                    childrenOf = setOf(CONFIGURATION_ROOT_KEY),
                ),
                // User rule 2026-11-27: the ▾ lays its configurations out as a tree to navigate ([configurationTree]).
                navigationTree = true,
            )),
            c(ADDED_LIST_CONTEXT, "default of an added elements section", ADDED_LIST_DEFAULT),
            // User 2026-12-05: its rows are its filter's answer - the actions on the elements added in the window it stands in.
            c(ACTIONS_SECTION_CONTEXT, "default of an actions section", Config(
                kinds = setOf(Kind.Action), pageTypesOnly = false, filters = Filters(actionsOf = ADDED_IN_THIS_WINDOW),
                // User 2026-12-12: a section appears with its window, from no caller: no caret of its own.
                barInEditMode = false,
            )),
            c(HISTORY_CONTEXT, "default of the History window", Config(
                kinds = setOf(Kind.HistoryUnit),
                // Newest first, as the History window listed them (checked on the desktop 2026-11-26: by name otherwise).
                sorts = listOf(SortMethod(Kind.HistoryUnit, SortKey.HistoryDate, descending = true)),
                sortFollowsDefault = false,
                actionsExpanded = true,
            )),
            // Four types: one node each, "New alarm" first in its own (user 2026-12-05) — they were one list by name.
            c(ALARMS_CONTEXT, "default of the Alarms window", Config(kinds = setOf(Kind.Alarm, Kind.Timer, Kind.Chrono, Kind.Reminder), navigationTree = true, actionsExpanded = true)),
            c(TASK_RELATIONS_CONTEXT, "default of the Task relations window", Config(kinds = setOf(Kind.TaskRelation), actionsExpanded = true)),
            c(CATEGORIES_CONTEXT, "default of the Categories window", Config(kinds = setOf(Kind.Category), actionsExpanded = true)),
            c(SHORTCUTS_CONTEXT, "default of the Keyboard shortcuts window", Config(kinds = setOf(Kind.Shortcut), actionsExpanded = true)),
            c(TASK_PICKER_CONTEXT, "default of a task cell's Edit Mode list", Config(
                kinds = setOf(Kind.Task),
                completion = Completion.TaskTitles,
                // User rule 2026-11-04: the tasks sorted by their title, the creation row before them ([pickerRows]).
                sorts = PICKER_SORTS,
                sortFollowsDefault = false,
            )),
            c(PRESENCE_TASKS_CONTEXT, "default of a presence row's tasks field", Config(kinds = setOf(Kind.Task))),
            c(PRESENCE_RELATIVE_CONTEXT, "default of a presence row's \"relative to\" field", Config(kinds = setOf(Kind.Task), sorts = PICKER_SORTS, sortFollowsDefault = false)),
            c(PRESENCE_CATEGORIES_CONTEXT, "default of a presence row's categories field", Config(kinds = setOf(Kind.Category))),
            // User 2026-12-09 (docs/general/window_row.md): its rows are what its configuration says — the items of this page's menu
            // ("In the left-side menu of"), under its bar and its page selector (pinned, the bar finding the selector too:
            // "Search text from row 2"). No type set: "Types: option" said nothing true of a menu's items.
            c(LATERAL_MENU_CONTEXT, "default of the left-side menu", LATERAL_MENU_DEFAULT),
            c(BLOCKS_CONTEXT, "default of an element's blocks", Config(kinds = setOf(Kind.CalendarBlock), sorts = listOf(SortMethod(Kind.CalendarBlock, SortKey.BlockStart)))),
        )
    }

    private val windowContextDefaults: Map<String, Config> by lazy { WINDOW_CONTEXTS.associate { it.first to it.third } }

    /** The code's default of the window context [id] ([WINDOW_CONTEXTS]). */
    fun contextDefault(id: String): Config = windowContextDefaults.getValue(id)

    /** The left-side menu's default ([LATERAL_MENU_CONTEXT]). */
    val LATERAL_MENU_DEFAULT: Config by lazy {
        Config(
            kinds = Kind.entries.toSet(),
            pageTypesOnly = false,
            filters = Filters(menuOf = MENU_OF_THIS_PAGE), barInEditMode = false,
            pinned = listOf(PINNED_SEARCH_BAR, PAGE_SELECTOR_KEY),
            filtersFrom = mapOf(Setting.SearchText to 2),
        )
    }

    /**
     * User 2026-12-09: **the left-side menu's configuration as an older build stored it, healed** — one written before its
     * rows were "In the left-side menu of"'s answer held the menu's items as options ("Types: option", nothing pinned): it
     * is given the menu's default rows, kinds and pinned rows, keeping the rest (its sorting, its display, its drag).
     */
    fun healedLateralMenu(config: Config): Config =
        // Only the shapes an older build could write — options alone (read since 2026-12-09 as "Entries of its field", what
        // its kept "Types: option" meant, [Config.decode]), or no type at all: "In the left-side menu of" turned off since
        // is the user's, and stays off.
        if (config.filters.menuOf != null || (config.filters.optionsOf == null && config.kinds != setOf(Kind.Option) && config.kinds.isNotEmpty())) config
        else config.copy(
            kinds = LATERAL_MENU_DEFAULT.kinds,
            pageTypesOnly = false,
            filters = config.filters.copy(menuOf = MENU_OF_THIS_PAGE, optionsOf = null),
            pinned = LATERAL_MENU_DEFAULT.pinned.let { if (PINNED_SEARCH_BAR in config.pinned) it else it - PINNED_SEARCH_BAR },
            filtersFrom = LATERAL_MENU_DEFAULT.filtersFrom + config.filtersFrom,
        )

    const val PAGE_SEARCH_CONTEXT: String = "page-search"
    const val CLAUDE_LOGS_CONTEXT: String = "claude-logs"
    const val RESILIENCE_CONTEXT: String = "resilience"
    const val ROOT_CONTEXT: String = "root"
    const val MD_CONTEXT: String = "md-element"
    const val ELEMENT_CONTEXT: String = "element"
    const val KIND_CONTEXT: String = "kind"
    const val NOTIFICATIONS_CONTEXT: String = "notifications"
    const val CALENDAR_CONTEXT: String = "calendar"
    const val WINDOW_TYPES_CONTEXT: String = "window-types"
    const val PRESENCE_EVOLUTIONS_CONTEXT: String = "presence-evolutions"
    const val MINIMUM_EVOLUTIONS_CONTEXT: String = "minimum-evolutions"
    const val CONTEXTS_CONTEXT: String = "contexts"
    const val CONTEXT_FIELD_CONTEXT: String = "context-field"
    const val ELEMENT_SELECTOR_CONTEXT: String = "element-selector"
    const val ADD_PARENT_CONTEXT: String = "add-parent"
    const val PARENTS_LIST_CONTEXT: String = "parents-list"
    const val CALENDAR_ADD_CONTEXT: String = "calendar-add"
    const val CALENDAR_AT_CONTEXT: String = "calendar-at"
    const val BLOCKS_CONTEXT: String = "blocks"
    const val HISTORY_CONTEXT: String = "history"
    const val LATERAL_MENU_CONTEXT: String = "lateral-menu"
    const val ALARMS_CONTEXT: String = "alarms"
    const val TASK_RELATIONS_CONTEXT: String = "task-relations"
    const val CATEGORIES_CONTEXT: String = "categories"
    const val SHORTCUTS_CONTEXT: String = "shortcuts"
    const val TASK_PICKER_CONTEXT: String = "task-picker"
    const val PRESENCE_TASKS_CONTEXT: String = "presence-tasks"
    const val PRESENCE_RELATIVE_CONTEXT: String = "presence-relative"
    const val PRESENCE_CATEGORIES_CONTEXT: String = "presence-categories"

    /**
     * **An element's own window with one of its rows pinned** ([ELEMENT_CONTEXT]): [keys] added, their kinds listed, the
     * row [pinned] in view — a deep copy, a task's weights, a period's schedule, an element's blocks.
     */
    fun pinnedElementConfig(keys: List<String>, kinds: Set<Kind>, pinned: String?, pickedBlocks: Set<String> = emptySet()): Config =
        contextDefault(ELEMENT_CONTEXT).copy(kinds = kinds, added = keys, pinnedActionRow = pinned, pickedBlocks = pickedBlocks)
    /** User 2026-12-22: the window of the scheduler's menu's "Life context" button ([lifeContextConfig]). */
    const val LIFE_CONTEXT: String = "life-context"
    const val CONFIGURATION_TREE_CONTEXT: String = "configurations-tree"
    const val ADDED_LIST_CONTEXT: String = "added-list"

    /**
     * User rule 2026-11-29: **"Added in window: this window"** ([Filters.addedIn]) - the window the list stands in, whose
     * own id the list's configuration need not know (a field's list, a copy of the window): the same configuration means
     * the same thing in each. Any other value is a Search window's id: a frame's (`Search#3`), or that of a window drawn
     * inside one - a field's pop-up, a drop-down, an actions section ([AddedList]).
     */
    const val ADDED_IN_THIS_WINDOW: String = "this"

    /**
     * User request 2026-11-29 (walked: *"the rows that are in any added elements list right now"*): **"Added in window: any
     * window"** - the added elements of EVERY Search window ([addedListsOf]: the frames, the pop-ups, the windows drawn in
     * another) and of the window the list stands in, each once, window after window in the order each added them.
     */
    const val ADDED_IN_ANY_WINDOW: String = "any"

    /**
     * User 2026-11-29 (*"Any pop-up window is a search window."*): **one Search window's added elements list** - any Search
     * window's: a frame's, a pop-up's (a field's list, the parents of a task, the tasks an evolution goes to), an actions
     * section's - by its id and title, the elements in the order added, and what takes some out of it ([remove]: that
     * window's own change, which for a field whose list is its caller's value writes that value; null where the window is
     * shown, not written from here - a menu button's saved window).
     */
    class AddedList(
        val id: String,
        val title: String,
        val added: List<String>,
        val remove: ((Set<String>) -> Unit)? = null,
        /** User request 2026-11-29: the window is open ([SearchWindowState.open]). */
        val open: Boolean = true,
        /** The window has a tab in the window bar ([SearchWindowState.tab]). */
        val tab: Boolean = false,
        /** Its added elements section is drawn ([SearchWindowState.addedShown]). */
        val addedShown: Boolean = true,
    ) {
        /** Whether the window is what [trait] says. */
        fun has(trait: AddedWindowTrait): Boolean = when (trait) {
            AddedWindowTrait.Open -> open
            AddedWindowTrait.NotOpen -> !open
            AddedWindowTrait.Tab -> tab
            AddedWindowTrait.NoTab -> !tab
            AddedWindowTrait.AddedShown -> addedShown
            AddedWindowTrait.AddedHidden -> !addedShown
        }

        /** Whether the window is every [traits] asks: one of each group checked ([AddedWindowTrait.group]); none checked, any. */
        fun matches(traits: Set<AddedWindowTrait>): Boolean =
            traits.groupBy { it.group }.values.all { group -> group.any(::has) }
    }

    /**
     * User request 2026-11-29 (walked: *"those that appear in 'added elements' list sections that are hidden but in an open
     * window that doesn't have a tab in the system tray"*): **what "Added in window: any window" may ask of the windows whose
     * lists it reads** ([Filters.addedInWindows]) — the check boxes of its row. Two of one [group] are either one; groups
     * are all asked. None checked: every window.
     */
    enum class AddedWindowTrait(val label: String, val group: Int) {
        Open("open", 0),
        NotOpen("not open (a menu button's saved window)", 0),
        Tab("with a tab in the window bar", 1),
        NoTab("without a tab (a pop-up, the left-side menu, a window inside another)", 1),
        AddedShown("its added elements shown", 2),
        AddedHidden("its added elements hidden", 2),
    }

    /** What "Added in window"'s check boxes say: "every window", or what is checked. */
    fun addedWindowTraitsLabel(traits: Set<AddedWindowTrait>): String =
        if (traits.isEmpty()) "every window" else AddedWindowTrait.entries.filter { it in traits }.joinToString(", ") { it.label.substringBefore(" (") }

    /**
     * **The added elements lists of [windows]** - `App`'s every Search window open or kept, the one list "State in each
     * window" and "Recent › Elsewhere" read ([SearchWindowState]) - those holding any, each window once.
     */
    fun addedListsOf(windows: List<SearchWindowState>): List<AddedList> =
        windows.filter { it.config.added.isNotEmpty() }.distinctBy { it.id }.map { w ->
            AddedList(
                w.id, w.title, w.config.added.distinct(), w.set?.let { set -> { keys -> set(w.config.copy(added = removing(w.config.added, keys))) } },
                open = w.open, tab = w.tab, addedShown = w.addedShown,
            )
        }

    /**
     * "Added in window: any window" ([ADDED_IN_ANY_WINDOW]): [own] - the window's own, [ownId]'s - then every other list's,
     * each once. User request 2026-11-29: only the lists of the windows that are what [traits] asks
     * ([Filters.addedInWindows], [AddedList.matches]) - the window's own among them only where its window is.
     */
    fun addedInAnyWindow(
        own: List<Result>,
        lists: List<AddedList>,
        ownId: String? = null,
        traits: Set<AddedWindowTrait> = emptySet(),
        resolveKeys: (List<String>) -> List<Result>,
    ): List<Result> {
        val kept = if (traits.isEmpty()) lists else lists.filter { it.matches(traits) }
        val ownKept = if (traits.isEmpty() || lists.any { it.id == ownId && it.matches(traits) }) own else emptyList()
        val ownKeys = ownKept.mapTo(HashSet(), ::keyOf)
        val others = kept.filter { it.id != ownId }.flatMap { it.added }.distinct().filter { it !in ownKeys }
        return if (others.isEmpty()) ownKept else ownKept + resolveKeys(others)
    }

    /**
     * User request 2026-11-29: **the lists holding each element**, by its key - what "Row layout"'s "in the added elements
     * of" says, and what a row's "remove from …" entries offer. [lists] in their order.
     */
    fun addedHolders(lists: List<AddedList>): Map<String, List<AddedList>> {
        val out = HashMap<String, MutableList<AddedList>>()
        for (list in lists) for (key in list.added) out.getOrPut(key, ::ArrayList) += list
        return out
    }

    /**
     * User rule 2026-11-29 (*"since the list in the added elements list section is a list like any other, what is in the
     * list only depends on its search configurations, which here would be: filter to only the rows that got added in window
     * [window id]; sort on the date the user added it in window [window id]; activate the mode 'added elements list' for
     * those rows"*): **the added elements list's configuration as it opens** - every type, a drop button on each row, and
     * those three. Nothing gives it its rows: its filter does ([results]' `addedRowsOf`). `task-tree.md` § *Listed from*.
     */
    val ADDED_LIST_DEFAULT: Config by lazy {
        Config(
            kinds = Kind.entries.toSet(), pageTypesOnly = false, dropButtons = true,
            filters = Filters(addedIn = ADDED_IN_THIS_WINDOW),
            sorts = ADDED_ORDER_SORTS, sortFollowsDefault = false,
            addedListMode = true, barInEditMode = false,
        )
    }

    /** What "Added in window" says of [id]: off, "this window", "any window", or the window's title and id. */
    fun addedInLabel(id: String?, lists: List<AddedList>, windows: List<WindowEntry> = emptyList()): String =
        when (id) {
            null -> "off"
            ADDED_IN_THIS_WINDOW -> "this window"
            ADDED_IN_ANY_WINDOW -> "any window"
            else -> (lists.firstOrNull { it.id == id }?.title ?: windows.firstOrNull { it.id == id }?.title)?.let { "$it ($id)" } ?: id
        }

    /** The added elements in the order they were added ([SortKey.AddedOrder]). */
    val ADDED_ORDER_SORTS: List<SortMethod> by lazy { listOf(SortMethod(null, SortKey.AddedOrder)) }

    /**
     * **Healed** (2026-11-29): an added elements list's configuration [stored] by a build before its rows came from its
     * filter ([StoredConfig.addedListMode] absent) said nothing of where they come from - its rows were given beside it.
     * It is read with [opened]'s "Added in window" and mode, and its order where it kept the default one; what the user
     * set in it (its bar, its types, its other filters) is kept. Any other configuration is [decoded] as it is.
     */
    fun healedAddedList(stored: String?, decoded: Config, opened: Config): Config {
        if (!opened.addedListMode || stored == null) return decoded
        val before = runCatching { configJson.decodeFromString(StoredConfig.serializer(), stored) }.getOrNull() ?: return decoded
        if (before.addedListMode != null) return decoded
        return decoded.copy(
            filters = decoded.filters.copy(addedIn = decoded.filters.addedIn ?: opened.filters.addedIn),
            sorts = if (decoded.sorts == DEFAULT_SORTS) opened.sorts else decoded.sorts,
            sortFollowsDefault = if (decoded.sorts == DEFAULT_SORTS) opened.sortFollowsDefault else decoded.sortFollowsDefault,
            addedListMode = true,
        )
    }
    const val ACTIONS_SECTION_CONTEXT: String = "actions-section"

    /**
     * The logs' entries newest first, whatever their kind: a log is read back from its end. ONE method (user rule
     * 2026-10-30): the date is common to a prompt, an answer and a reasoning chain, so it orders them together.
     */
    val CLAUDE_SORTS: List<SortMethod> by lazy { listOf(SortMethod(null, SortKey.Date, descending = true)) }

    /** The log entry kind a Claude kind lists. */
    fun claudeLogKindOf(kind: Kind): ClaudeLogKind? =
        when (kind) {
            Kind.ClaudePrompt -> ClaudeLogKind.Prompt
            Kind.ClaudeAnswer -> ClaudeLogKind.Answer
            Kind.ClaudeReasoning -> ClaudeLogKind.Reasoning
            else -> null
        }

    /**
     * What the id of a chord mapped to a window wears as a [Kind.Shortcut] row, where the app's own shortcuts are
     * named by their [GlobalShortcut] name: `window:ws-3` (user rule 2026-10-12).
     */
    const val WINDOW_SHORTCUT_PREFIX: String = "window:"

    /**
     * What the period edit window's resilience button types into the actions' filter ([Config.actionQuery]): the
     * one action it finds is [AddedAction.TaskResilience].
     */
    const val RESILIENCE_ACTION_QUERY: String = "Resilience"

    /**
     * The Search window the period edit window's resilience button opens (user rule 2026-10-01): the tasks only, and
     * of them only the schedulable ones ([Filters.taskSchedulable] yes — a resilience on a parent is a number nothing
     * reads), its actions filtered down to the resilience one, whose period field is set to [periodKind].
     */
    fun resilienceSearchConfig(periodKind: String): Config =
        contextDefault(RESILIENCE_CONTEXT).copy(resiliencePeriod = periodKind)

    /**
     * **An element's own window** (user rule 2026-10-01): the Search window of [kind] holding the element [id] alone in
     * its added list, so its top right quarter holds every action on it — what replaced the element's edit window.
     */
    /**
     * User rule 2026-11-19: **the Search window of the global root task cell alone**: the scheduler's left-side menu's
     * default "Root" button. No type checked, the root included, the button following its open rows
     * ([Config.buttonFollowsExpansion]).
     */
    fun rootSearchConfig(): Config = contextDefault(ROOT_CONTEXT)

    /**
     * User 2026-12-22 (*"The default button 'life context' … must now open a window with this search configuration"*): every
     * md element, by category ([Config.categoryTree]).
     */
    fun lifeContextConfig(): Config = contextDefault(LIFE_CONTEXT)

    /**
     * User rule 2026-11-20: the Search window of ONE md element ([MdDomain.LIFE_CONTEXT_ID] for the menu's default), listed
     * alone and added, so its text is drawn in the actions.
     */
    fun mdSearchConfig(id: String): Config {
        val key = Kind.Md.name + "/" + id
        val base = contextDefault(MD_CONTEXT)
        return base.copy(filters = base.filters.copy(includedElements = base.filters.includedElements + key), added = base.added + key)
    }

    /** The md element a Search configuration shows alone ([mdSearchConfig]), or null. */
    fun soleMdOf(config: Config?): String? =
        config?.filters?.includedElements?.singleOrNull()?.takeIf { config.kinds.isEmpty() && it.startsWith(Kind.Md.name + "/") }
            ?.substringAfter('/')

    fun elementSearchConfig(kind: Kind, id: String): Config =
        contextDefault(ELEMENT_CONTEXT).copy(kinds = setOf(kind), added = listOf(kind.name + "/" + id))

    /** What a quota's search ([QuotaEntry.movesOn]) looks for, in a few words; null: nothing. */
    fun quotaLooksText(stored: String): String? {
        val config = stored.takeIf { it.isNotBlank() }?.let(Config::decode) ?: return null
        val types = Kind.entries.filter { it in config.kinds }.joinToString(", ") { it.label }
        val typed = (listOf(config.query) + config.extraQueries).filter { it.isNotBlank() }.joinToString(", ") { "\"" + it + "\"" }
        val set = activeSettings(config).joinToString(", ") { it.label }
        return listOf(types, typed, set).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /**
     * **Every element of a kind** (user rule 2026-10-04): the Search window listing [kind] alone, nothing filtered and
     * nothing added — what a creation row's "Search every element of the kind" opens ([AddedAction.CreationSearchAll]).
     */
    fun kindSearchConfig(kind: Kind): Config = contextDefault(KIND_CONTEXT).copy(kinds = setOf(kind))

    /**
     * User 2026-12-01: **the Token limits window** - the quotas carrying the category "token limits" (its children,
     * [TokenLimits.TOKEN_LIMITS_KEY]), each row its title and its target progression: "Claude: 43 %".
     */
    fun tokenLimitsConfig(): Config {
        val base = kindSearchConfig(Kind.Quota)
        return base.copy(
            filters = base.filters.copy(childrenOf = setOf(TokenLimits.TOKEN_LIMITS_KEY)),
            rowLayout = listOf(RowPart.Title, RowPart.Progression),
        )
    }

    /**
     * **The notifications window** (user rule 2026-10-04): the Search window the app opens when a notification —
     * written, spoken or both — fires while the app is not in focus. It lists the notifications posted from
     * [sinceMillis] on: the instant the app LOST the focus, so what the user was there to see is not in it. The window
     * stays, and goes on gathering, until the user closes it; the next one starts at the next loss of focus.
     */
    fun notificationsConfig(sinceMillis: Long): Config =
        contextDefault(NOTIFICATIONS_CONTEXT).let { it.copy(filters = it.filters.copy(notificationsSinceMillis = sinceMillis)) }

    /**
     * A [Kind.Notification] row's id: the instant it was posted at and its place among the notifications posted at
     * that very instant (two can share one) — see [notificationIds], which is where the place is counted.
     */
    fun notificationId(entry: org.example.project.scheduler.state.NotificationLogEntry, ordinal: Int): String =
        entry.timeMillis.toString() + "#" + ordinal

    /**
     * The ids of [log]'s notifications, in the log's order. The place in an id is counted among the notifications of
     * the SAME INSTANT, not along the log: the log is a rolling tail, and an id that was a place in it changed for
     * every notification each time the oldest one was dropped — an added notification, or one a calendar shows
     * ([CalendarNotifications]), then named another, or nothing (2026-10-13).
     */
    fun notificationIds(log: List<org.example.project.scheduler.state.NotificationLogEntry>): List<String> {
        val seen = HashMap<Long, Int>()
        return log.map { entry ->
            val ordinal = seen[entry.timeMillis] ?: 0
            seen[entry.timeMillis] = ordinal + 1
            notificationId(entry, ordinal)
        }
    }

    /**
     * The keys ([keyOf]) of the notifications posted from [sinceMillis] on, newest first — what the notifications
     * window ([notificationsConfig]) lists, and so what the app ADDS to it (user rule 2026-10-13: *"The unfocused notif
     * window has all the notification elements in the result list in the added elements list as well"*).
     */
    fun notificationKeysSince(log: List<org.example.project.scheduler.state.NotificationLogEntry>, sinceMillis: Long): List<String> {
        val ids = notificationIds(log)
        return log.indices.filter { log[it].timeMillis >= sinceMillis }
            .sortedByDescending { log[it].timeMillis }
            .map { Kind.Notification.name + "/" + ids[it] }
    }

    /** What a scheduler RUN's row id starts with ([schedulerRunId]) — no history category is called that. */
    private const val RUN_ID_PREFIX: String = "run#"

    /**
     * User rule 2026-10-06: **the scheduler engine's entries among the History Unit rows** — each set of rules it found
     * ([org.example.project.scheduler.state.SchedulerRunEntry]: a re-plan, a horizon extension, rules adopted from a
     * peer, a mode switch), what the History window lists under "Scheduler engine". The id is what the run IS — its
     * instant, event, horizon and panel count — never its place in a list that drops its oldest.
     */
    fun schedulerRunId(run: org.example.project.scheduler.state.SchedulerRunEntry): String =
        RUN_ID_PREFIX + run.timeMillis + "#" + run.kind.ordinal + "." + run.horizonMillis + "." + run.panelCount

    /** Whether a [Kind.HistoryUnit] row's id names a run of the scheduler engine ([schedulerRunId]) rather than a unit. */
    fun isSchedulerRunId(id: String): Boolean = id.startsWith(RUN_ID_PREFIX)

    /** The instant of the run a row id names, or null for anything else. */
    fun schedulerRunTimeOf(id: String): Long? =
        if (isSchedulerRunId(id)) id.removePrefix(RUN_ID_PREFIX).substringBefore('#').toLongOrNull() else null

    /**
     * User rule 2026-11-27: **the instant a row is dated at** — the one statement of it, read by the date sort
     * ([SortKey.Date], [SortKey.HistoryDate], [SortKey.NotificationDate]) and the "Dated on" filter ([Filters.datedOnDays]):
     * a history unit's commit, a scheduler run's, a notification's post, a log entry's writing. Null for a row with no
     * date of its own.
     */
    fun dateOf(state: SchedulerState, row: Result): Long? {
        val id = (row as? ItemResult)?.id ?: return null
        return when (row.kind) {
            Kind.HistoryUnit -> schedulerRunTimeOf(id) ?: historyUnitOf(state, id)?.timeMillis
            Kind.Notification -> notificationTimeOf(id)
            in CLAUDE_KINDS -> ClaudeLogCatalog.timeOf(id)
            // User 2026-12-09 (*"run every timer created earlier that day"*): any other element is dated at its creation.
            else -> createdAt(state, keyOf(row))
        }
    }

    /**
     * User 2026-12-09: **when the element [key] was created** — the earliest history unit that created it
     * ([org.example.project.scheduler.state.createdElements]); null where none the account holds did (made before the
     * history kept it, a unit purged since, a reminder: no unit records them). Read off the histories, never stored: what
     * an element is dated at ([dateOf]: "Dated from", "Dated on", the date sort) and its "Created" fact ([factsOf]). Built
     * once per histories value.
     */
    fun createdAt(state: SchedulerState, key: String): Long? {
        val cached = createdIndex
        val index =
            if (cached != null && cached.first === state.histories) cached.second
            else HashMap<String, Long>().also { out ->
                for (category in HistoryCategory.entries) for (unit in state.histories.forCategory(category).units) {
                    for (element in unit.delta.createdElements) {
                        val at = out[element.key]
                        if (at == null || unit.timeMillis < at) out[element.key] = unit.timeMillis
                    }
                }
            }.also { createdIndex = state.histories to it }
        return index[key]
    }

    @Volatile
    private var createdIndex: Pair<org.example.project.scheduler.state.SchedulerHistories, Map<String, Long>>? = null

    /** The run a row id names among [runs], or null once it has left the list (it is kept in memory only). */
    fun schedulerRunOf(runs: List<org.example.project.scheduler.state.SchedulerRunEntry>, id: String): org.example.project.scheduler.state.SchedulerRunEntry? =
        runs.lastOrNull { schedulerRunId(it) == id }

    /** How a run of the scheduler engine says where it comes from, in its row's detail and in "Made in". */
    const val SCHEDULER_ENGINE_LABEL: String = "Scheduler engine"

    /**
     * One choice of the history units' **"Made in"** (user rule 2026-10-06): a window of the app — or the scheduler
     * engine, where the sets of rules were made. The engine is not a window (nothing focuses it, and the History
     * window lists it as a source of its own), so it is a choice beside them rather than one more [HistoryWindow].
     */
    sealed interface MadeIn {
        val label: String

        data object Engine : MadeIn {
            override val label: String get() = SCHEDULER_ENGINE_LABEL
        }

        data class Window(val window: HistoryWindow) : MadeIn {
            override val label: String get() = window.label
        }
    }

    /** Every choice of "Made in": the scheduler engine first, then the windows in their own order. */
    val MADE_IN_CHOICES: List<MadeIn> = listOf<MadeIn>(MadeIn.Engine) + HistoryWindow.entries.map { MadeIn.Window(it) }

    /** The instant the notification a [Kind.Notification] row's id names was posted at, or null for a malformed id. */
    fun notificationTimeOf(id: String): Long? = id.substringBefore('#').toLongOrNull()

    /** Whether [config] is a notifications window's ([notificationsConfig]): the notifications, from an instant on. */
    fun isNotificationsWindow(config: Config): Boolean =
        config.kinds == setOf(Kind.Notification) && config.filters.notificationsSinceMillis != null

    /**
     * Whether [config] is a notifications window's as the app keeps it (user rule 2026-10-06): nothing of its search
     * configuration changed, and nothing added but notifications — which the app adds itself, every one the window
     * lists ([notificationKeysSince], user rule 2026-10-13). Only such a window goes on gathering — once the user has
     * changed its search or added something else, the next notification out of focus opens a new one beside it.
     */
    fun isUntouchedNotificationsWindow(config: Config, defaults: List<ContextDefault> = emptyList()): Boolean {
        val since = config.filters.notificationsSinceMillis ?: return false
        // What the app writes itself (the calendar's view of the notifications) and what the hand opens or picks in the
        // actions section are no change of the window's search; an element added beside the calendar is.
        val search = config.copy(added = emptyList(), calendarView = "", calendarDay = null, calendarDayMode = null, toggledActionRows = emptySet(), pinnedActionRow = null, pinOpenedRows = emptySet())
        // As it opened: its context's default as the account has it ([ContextDomain.opened]).
        return search == ContextDomain.opened(defaults, notificationsConfig(since)) && config.added.all { it == CALENDAR_KEY }
    }

    /**
     * User rule 2026-11-12: **the "unfocused notif" window** — one Search window: the notifications posted since
     * [sinceMillis] in its search section ([notificationsConfig]), the calendar element added, and the calendar in its
     * actions section showing [notificationIds] as chips. It was a Search window and a calendar window under it.
     */
    fun notificationsWindowConfig(sinceMillis: Long, notificationIds: List<String>): Config =
        calendarWindowConfig(
            notificationsConfig(sinceMillis).copy(
                calendarView = org.example.project.scheduler.domain.CalendarNotifications.WindowConfig(notificationIds).encode(),
            ),
        )

    /** What a Search window is called, on its head and on its tab of the window bar. */
    const val WINDOW_TITLE: String = "Search"

    /** What the notifications window ([notificationsConfig]) is called instead (user rule 2026-10-06). */
    const val NOTIFICATIONS_WINDOW_TITLE: String = "unfocused notif"

    /**
     * **The title of the Search window showing [config]** — read off the configuration, so it follows every change of
     * it and comes back with the window after a restart (user rule 2026-10-15: *"Make the title of a Search window
     * update with the Search configurations … if the configuration is simply only timers, it is 'all timers' …
     * Since there are an infinite number of them, … for the config only timers and can be added to the calendar before
     * 1995, just name it 'all timers' as well"*). So it says the KINDS and the text typed, never a filter:
     *  - the notifications window has a name of its own (user rule 2026-10-06), [NOTIFICATIONS_WINDOW_TITLE];
     *  - one to three kinds: "all timers", "all timers and alarms", "all tasks, timers and alarms";
     *  - more: "all tasks, timers and 4 more kinds"; every kind: "everything", or "everything but timers" with one or
     *    two left out; none: "nothing";
     *  - with text typed, the kinds it is looked for in: `timers matching "tea"`.
     * A name the user gave the window ([WindowFrameHost.tabTitles] — a lateral-menu button's, or "Rename") is shown in
     * its place, by the frame.
     */
    fun windowTitle(config: Config): String {
        if (isNotificationsWindow(config)) return NOTIFICATIONS_WINDOW_TITLE
        // Of the kinds the window offers (user rule 2026-11-04, [Config.pageTypesOnly]): a page's few kinds all checked
        // are named ("all prompts, answers and reasoning chains"), never "everything".
        val offered = config.offeredKinds
        val kinds = offered.filter { it in config.searchedKinds }
        val left = offered.filter { it !in config.searchedKinds }
        fun list(names: List<String>): String =
            if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + " and " + names.last()
        val what =
            when {
                kinds.isEmpty() -> return "nothing"
                left.isEmpty() && kinds.size > 3 -> "everything"
                left.size <= 2 && kinds.size > 3 -> "everything but " + list(left.map { it.plural })
                kinds.size <= 3 -> list(kinds.map { it.plural })
                else -> kinds.take(2).joinToString(", ") { it.plural } + " and ${kinds.size - 2} more kinds"
            }
        val query = config.query.trim()
        return when {
            query.isNotEmpty() -> "$what matching \"$query\""
            what.startsWith("everything") -> what
            else -> "all $what"
        }
    }

    /**
     * Whether the notifications window is owed (user rule 2026-10-04): a notification was posted while the app was NOT
     * in focus — at or after [unfocusedSinceMillis], the instant it lost it (null: it has the focus and never lost it
     * since this was last asked) — that the window has not been shown for yet ([answeredAtMillis], the last one it
     * was; null = none).
     */
    fun notificationsWindowOwed(lastNotificationAtMillis: Long?, unfocusedSinceMillis: Long?, answeredAtMillis: Long?): Boolean =
        lastNotificationAtMillis != null && unfocusedSinceMillis != null &&
            lastNotificationAtMillis >= unfocusedSinceMillis &&
            (answeredAtMillis == null || lastNotificationAtMillis > answeredAtMillis)

    /** The kinds the added CREATION rows make, in the drop-down's order ([CREATABLE]), each once. */
    fun creationKinds(added: List<Result>): List<Kind> {
        val made = added.filter { it.kind == Kind.Creation }.filterIsInstance<ItemResult>().mapTo(HashSet()) { it.id }
        return CREATABLE.filter { it.name in made }
    }

    /**
     * The kinds whose action groups [added] brings (the top right section's `onlyKinds`): the kind each element is
     * acted on as ([actionKindOf]) and its own — a "New quota" row is acted on as a quota AND is a creation row, so it
     * brings the quota's default-configuration actions and the creation row's own.
     */
    fun actionKindsOf(added: List<Result>): Set<Kind> =
        added.flatMapTo(HashSet()) { listOf(actionKindOf(it), it.kind) }

    /**
     * **A search that filters nothing** — what Reset "cancels the whole configuration" to (user rule 2026-10-15: *"it
     * means no filter, so every possible element are shown, so the element type selector has everything selected"*):
     * every kind checked, no text, every filter, sort and selection at its default and nothing added. Not [Config]'s
     * default, which checks the tasks alone. A getter: [Config]'s defaults are declared further down this object, and a
     * value built here would read them before they are set.
     */
    val CLEARED_CONFIG: Config
        get() = clearedConfig("")

    /**
     * [CLEARED_CONFIG] of a window on the page [page]: every kind checked and offered, and nothing else — what its Search
     * button opens (user rule 2026-11-26: *"I want every search configuration off for the default 'Search button' in all
     * feature pages"*; until then each page's offered its own types alone, the logs' newest first).
     */
    fun clearedConfig(page: String): Config = Config(kinds = Kind.entries.toSet(), page = page)

    /** The Task Scheduler's page id. */
    const val TASK_SCHEDULER_PAGE: String = ""

    /**
     * What the Search window's **Reset** puts in the place of [current]: the configuration the window [opened] with
     * while it has changed since — so a window opened on something ("edit…" on the calendar) goes back to it (user rule
     * 2026-10-02) — else the whole configuration cancelled ([CLEARED_CONFIG]), so a second click comes back to the
     * opening one (anomaly 2026-10-15: the History Search button's window, reset as it opened, went to the default
     * configuration — the tasks checked — and nothing brought its history units back). The WHOLE configuration:
     * filters, sorts and added elements included. Equal to [current] when there is nothing to reset. Never its page
     * ([Config.page]): a window reset stays on the page it is on.
     */
    fun resetConfig(current: Config, opened: Config?): Config =
        if (opened != null && current != opened) opened else clearedConfig(current.page).copy(context = current.context)

    /**
     * [config] for a Search window opened from the Search window [sourceId] holding [source] (user rule 2026-10-18):
     * linked to it ([Config.openedFrom]), and holding the calendar right-click it came from
     * ([Config.calendarClickMillis]) unless [config] holds one of its own — so its time fields offer "Right-click time"
     * as the first window's do.
     */
    fun linkedConfig(config: Config, sourceId: String, source: Config): Config =
        config.copy(openedFrom = sourceId, calendarClickMillis = config.calendarClickMillis ?: source.calendarClickMillis)

    /** The Search configuration a [Kind.Window] creation row opens: every window TYPE, once. */
    val WINDOW_TYPES_CONFIG: Config
        get() = contextDefault(WINDOW_TYPES_CONTEXT)

    /**
     * Whether the window rows list every window (every copy, every per-object window) or ONE row per window TYPE
     * ([WindowEntry.type]) — the Configuration Search window's "Duplicates" filter.
     */
    enum class WindowDuplicates(val label: String) { Shown("shown"), Hidden("hidden") }

    /** User rule 2026-12-16: whose windows a [Kind.Window] list shows ([Filters.windowDevice]). */
    enum class WindowDevice(val label: String) {
        ThisDevice("this device"),
        OtherDevices("other devices"),
    }

    /**
     * Where a window stands, as its row says it: on screen, reduced to the window bar along the bottom of the
     * app (minimized, `popups.md`), or not open at all. This order is the sort key's.
     */
    enum class WindowStatus(val label: String) {
        Open("open"),
        Minimized("minimized"),
        NotOpen("not open"),
    }

    /**
     * One window of the app, as a [Kind.Window] row lists it: [id] is its frame id (`Search`, `Search#2`,
     * `TaskEdit#3`) — what opening the row brings back — and [title] what its head reads. Every open window is one
     * entry, each copy and each per-object window on its own; a lateral-menu window that is not open is one entry
     * too, so it can be found and opened from here. Built by `App` from its windows, never stored.
     */
    data class WindowEntry(
        val id: String,
        val title: String,
        val status: WindowStatus,
        /**
         * The window's TYPE, which the "Duplicates: hidden" filter lists once: a lateral-menu window's kind, a
         * per-object window's [org.example.project.ui.ObjectWindowKey.Kind] (so the default timer's window is not a
         * timer's window), else its frame id's base.
         */
        val type: String = id,
        /** What a row of that type is called. */
        val typeTitle: String = title,
        /** A TYPE no window is open of — listed only one-per-type, never as a window of its own. */
        val placeholder: Boolean = false,
        /**
         * User rule 2026-10-12: this entry is NOT a window — it is **a chord the user mapped to a window**, handed in
         * with `App`'s windows because, like them, it is the device's and not the account's ([id] is the mapping's).
         * A [Kind.Shortcut] row, never a [Kind.Window] one.
         */
        val mapping: WindowChord? = null,
        /**
         * User rule 2026-11-22: a Search window's configuration in one line ([windowConfigurationSummary]), drawn after its
         * state in the row's detail; null for a window that has none (or that only the history still names).
         */
        val configuration: String? = null,
        /** The types that configuration lists — what "Lists types" reads ([Filters.windowListedKinds]). */
        val listedKinds: Set<Kind> = emptySet(),
    ) {
        /** What a mapping says: the window it brings back (null: none chosen yet) and its chord (null: none yet). */
        data class WindowChord(val windowTitle: String?, val chord: String?)

        companion object {
            /** A one-per-type row's id: what opening it asks `App` for. */
            const val TYPE_PREFIX: String = "type:"

            /**
             * User rule 2026-12-16: a window another device of the account has open, from its published row
             * ([org.example.project.scheduler.domain.DeviceWindow]): `device:<device tag>/<frame id>`. Shown, never opened here.
             */
            const val DEVICE_PREFIX: String = "device:"
        }
    }

    /**
     * User rule 2026-11-16, "Where to search": **a part of a row the bars can be matched against** ([Filters.searchIn],
     * [fieldsMatch]): its id ([keyOf] without its kind), its name, its description ([descriptionOf]), the labels of
     * its buttons ([buttonLabelsOf]).
     */
    /**
     * What of a row the bars are matched against. [Facts] (user rule 2026-11-27, *"can you guarantee that any random request
     * … the user will be able to get the result list?"*): each "label: value" line the row's deep copy writes ([factsOf]) —
     * so the bars, their formula (AND, OR, NOT) and a regular expression reach every fact the app has of a row.
     */
    enum class SearchField { Id, Name, Description, Buttons, Facts }

    /** [Filters.childDistance] for every level below a row: its children, theirs, and so on ("any"). */
    const val CHILD_DISTANCE_ANY: Int = 0

    /** What the bars are matched against by default ([Filters.searchIn]): the name alone. */
    val DEFAULT_SEARCH_IN: Set<SearchField> = setOf(SearchField.Name)

    /** What a search bar's completion list offers ([Config.completion]). */
    enum class Completion(val label: String) {
        TaskTitles("task titles"),
    }

    /**
     * User rule 2026-11-02: the options of the search bar's completion list: each once, never the text in the bar (a
     * blank title completes nothing). The title suggestions' own order ([SchedulerDomain.titleSuggestions]).
     */
    fun completionOptions(state: SchedulerState, completion: Completion?, query: String): List<String> =
        when (completion) {
            null -> emptyList()
            Completion.TaskTitles ->
                SchedulerDomain.titleSuggestions(state, query.trim())
                    .filter { it.isNotBlank() && !it.equals(query.trim(), ignoreCase = true) }
                    .distinct()
        }

    /**
     * The window's configuration: what is typed in the bar, which kinds are checked, and the per-kind
     * [Filters] the Configuration Search window edits. **Local-only view state** — kept on this device with the
     * window's placement, so the window comes back as it was left after a close or a restart, and never
     * synced: how the user is looking for something is not a fact about the account.
     */
    data class Config(
        val query: String = "",
        /**
         * User rule 2026-11-06: **the search bars the user added** to the window's own ([query] is bar 1, these are 2, 3…),
         * and the formula that puts them together ([queryFormula], [SearchBarFormula]) — blank: every bar at once.
         */
        val extraQueries: List<String> = emptyList(),
        val queryFormula: String = "",
        val kinds: Set<Kind> = setOf(Kind.Task),
        val filters: Filters = Filters(),
        /** Dominant first ([SortMethod]). */
        val sorts: List<SortMethod> = DEFAULT_SORTS,
        /**
         * User rule 2026-10-30: whether [sorts] follow the configuration's DEFAULT sorting ([defaultSortsOf]) — true
         * from the window's opening and from each click on the Sort by's "Default" button, until the user changes the
         * sorting. While true, each new search configuration gets its default ([withDefaultSortFollowed]).
         */
        val sortFollowsDefault: Boolean = true,
        /**
         * The **added elements** — the Search window's right half — as result keys ([keyOf]), in the order they
         * were added, each once. Kept with the rest of the configuration: local-only, never synced. A key whose
         * element is gone is kept but lists nothing ([resolve]).
         */
        val added: List<String> = emptyList(),
        /**
         * User rule 2026-11-21: **the caller the [added] elements were added for** — a field's window ([PopupSearchField]):
         * the set of elements of the actions section's group its field stands in, by their keys ([fieldCallerOf]). Its
         * added elements come back when the field opens it again from that caller, and are lost from another (*"the field
         * F for only E1 and E2 doesn't exist anymore"*). Since 2026-11-27 the caller the window was last opened by,
         * whatever it holds: the whole window comes back for it ([fieldWindowReopened]). Null: opened by no such caller
         * (a configuration of before 2026-11-27 with nothing added).
         */
        val addedFor: String? = null,
        /**
         * The **actions' filter** (user rule 2026-10-01): what finds an action by name — the Added elements
         * configurations window's bar — applied to that window AND to this window's top right quarter. Kept with the
         * rest of the configuration, so it belongs to this Search window and not to the configurations window.
         */
        val actionQuery: String = "",
        /**
         * User rule 2026-11-12: **the rows of the actions section whose open state is not the default one**, by
         * [ActionGroup.id] or [microGroupId] — every row has its expansion arrow, and opens or closes against the default
         * ([isActionRowOpen]: every row closed, but the top ones while [actionsExpanded]). Kept with the rest of the
         * window's configuration. It replaced the retracted groups of 2026-10-10, which were open by default.
         */
        val toggledActionRows: Set<String> = emptySet(),
        /**
         * User rule 2026-11-25: **the pinned row of the actions section** ([ActionGroup.id] or [microGroupId]), null for
         * none. Pinned from its right-click menu, it is opened; and whenever the added elements change, if it can be
         * reached by opening rows, it and its ancestors are opened and the section scrolls it to its top
         * ([withPinnedActionRowOpen]). One per window: pinning a row unpins the one before. Kept with the window's id.
         */
        val pinnedActionRow: String? = null,
        /**
         * User rule 2026-11-26 (anomaly: *"I unpinned the row, but it is still open when the added elements is different
         * but the row still exists"*): **the rows a pin opened** ([withPinnedActionRowOpen]) — closed again at the next
         * change of the added elements once no pin needs them ([withPinOpeningsUndone]).
         */
        val pinOpenedRows: Set<String> = emptySet(),
        /**
         * User 2026-12-09, a search configuration ([Setting.PinWhen]): **the action rows pinned while the added elements
         * answer a condition, unpinned once they no longer do** ([withConditionalPins]) — the first that holds wins. By
         * default an md element alone pins its "Text".
         */
        val pinWhen: List<PinWhen> = DEFAULT_PIN_WHEN,
        /**
         * User 2026-12-12, a search configuration ([Setting.BarInEditMode]), on by default: **when the window appears from
         * its caller, its search bar is in edit mode** — the caret in it, the first letters typed its query.
         */
        val barInEditMode: Boolean = true,
        /**
         * User 2026-12-16 (*"set the display mode to 'check box' mode, and W will show … a check box on the left"*), a search
         * configuration ([Setting.CheckBoxes]): **each row drawn with a check box at its left, checked while the row is one of
         * the window's added elements** — checking adds it, unchecking takes it out: the elements the actions then act on.
         */
        val checkBoxes: Boolean = false,
        /**
         * User rule 2026-11-12, a search configuration ([Setting.GroupByAddedElements]): **the actions grouped by the
         * added elements they act on**, from the largest set of them to the smallest — each group a row whose children
         * are its actions ([actionGroups]). Off: one flat list of action rows, each naming the elements it acts on.
         */
        val actionsGrouped: Boolean = true,
        /**
         * User rule 2026-11-12, a search configuration ([Setting.ExpandResults]): **the top rows open by default**, not
         * their children. Off (the default): every row closed until its arrow opens it.
         */
        val actionsExpanded: Boolean = false,
        /**
         * User rule 2026-12-08 ([Setting.ShowExpandedChildren]): whether an expanded result row draws its task sub-tree
         * or its element's linked children. On by default to preserve existing windows; the row's expanded state
         * remains local view state.
         */
        val showExpandedChildren: Boolean = true,
        /**
         * User rule 2026-11-27, a search configuration ([Setting.NavigationTree], *"set to on … search configurations for
         * some contexts, so that in some contexts the elements are organized in an intuitive tree structure"*): **the rows
         * laid out as a tree to navigate** — "Recent", "Currently on", "Relevant here", "Default for this", the groups, the
         * types, then the flat list of every row ([configurationTree]). On in the ▾'s context alone
         * ([CONFIGURATION_TREE_CONTEXT]); off, the ▾ lists every configuration flat, in the tree's order.
         */
        val navigationTree: Boolean = false,
        /**
         * User 2026-12-22 (*"Add the search configuration that for the tree system replaces parent-children with a minimum-node
         * DAG, based on the categories associated with the elements"*, [Setting.CategoryTree]): **the rows laid out by their
         * categories** ([categoryTreeOf]) — a category's row opens on the elements in it and the categories under it, and no
         * row opens on its own children. Wins over [navigationTree]. On in the Life context window ([LIFE_CONTEXT]).
         */
        val categoryTree: Boolean = false,
        /**
         * `docs/general/window_row.md` § *Tree navigation*, a section since removed (*"If the user wants another order, they can change it in the search
         * configuration"*, [Setting.CategoryOrder]): **the categories of [categoryTree] one under the other in this order**, by
         * [ElementTree.categoryKey], the highest first. Those not in it are where the app puts them.
         */
        val categoryOrder: List<String> = emptyList(),
        /**
         * The same section (*"expanding can display the sub-list under the row with an offset to the right, or show them in a pop-up
         * window"*, [Setting.ExpandInPopup]): **a row's arrow opens its sub-list in a pop-up window** ([expandedPopupConfig]).
         */
        val expandInPopup: Boolean = false,
        /** What such a pop-up of a tree's row lists: the rows under that one ([NavigationTree.rowsOf]). Of a pop-up alone, never stored. */
        val treeRoot: String? = null,
        /**
         * User rule 2026-11-12, a search configuration ([Setting.SearchSortsOnly]): **the section's search bar sorts,
         * and hides nothing** — the behaviour of 2026-10-11 ([sortedByActionSearch]: the groups never filtered, the
         * actions sorted inside them, the list back to its top). Off: it filters as a search does — an action listed
         * only if it answers, a group only while one of its actions does.
         */
        val actionSearchSortsOnly: Boolean = true,
        /**
         * User rule 2026-11-14, "Arrange by dragging" ([Setting.MenuCustomizing]): **a press selects, nothing activates,
         * and a held press drags the selected rows** — in any Search window. The left-side menu keeps its own order (its
         * items); any other list keeps it in [arranged].
         */
        val menuCustomizing: Boolean = false,
        /**
         * User rule 2026-11-14: **the order the user dragged the rows into** ([arrangedResults]), by result key — read
         * while [menuCustomizing] is on. Rows not in it follow, in the list's own order.
         */
        val arranged: List<String> = emptyList(),
        /**
         * User rule 2026-11-12, a search configuration ([Setting.DropButtons]): **every element of the list with a button to
         * drop it** — the "List of parents" takes the parent off ([ElementTree.parentIntents]); any other Search window takes
         * the row off its list ([Filters.excludedElements]). Off by default.
         */
        val dropButtons: Boolean = false,
        /**
         * User rule 2026-11-29, a search configuration ([Setting.AddedListMode]): **the rows are the added elements of the
         * window the list stands in** - a row's menu removes it from that window's list, keeps it alone or shows its actions
         * alone, where another list's adds it. What the added elements list opens with, beside "Added in window: this window"
         * ([Filters.addedIn]) and its sort by "when added to the window" ([SortKey.AddedOrder]).
         */
        val addedListMode: Boolean = false,
        /**
         * User 2026-12-05, a search configuration ([Setting.ClickAdds]): **a click on a row adds its element to the window's
         * added elements, a second click takes it out** ([withClicked]) — the rows clicked one after another all stay, no
         * Ctrl needed, and a Shift+click adds the range. Off: a click selects, and a selected row is shown added only while
         * it is selected. On in the calendar's "add…" ([CALENDAR_ADD_CONTEXT]).
         */
        val clickAdds: Boolean = false,
        /**
         * User rule 2026-11-19, a search configuration ([Setting.ButtonFollowsExpansion]): *"when on updates the button in the
         * left-side menu automatically only for which rows are expanded"*: the menu button that opened this window keeps its
         * open rows as they are opened and closed, and nothing else of the window. Off by default.
         */
        val buttonFollowsExpansion: Boolean = false,
        /**
         * User rule 2026-11-25, a search configuration ([Setting.Separators]): **the horizontal separators between the groups
         * of a list's rows** — a window's own background options, then a section's of it. Off but in a menu's list
         * ([OPTION_SEARCH]).
         */
        val separators: Boolean = false,
        /**
         * User rule 2026-11-27, a search configuration ([Setting.RightClickChecksAlone]): **a right-click on a row with a check
         * box checks it and unchecks every other one of the list**, the row menu opened by Shift + right-click instead.
         */
        val rightClickChecksAlone: Boolean = false,
        /**
         * `docs/scheduler/calendar requirements.md` § *drag in the calendar* (user 2026-12-20, [Setting.UserDragOnCalendarOption]):
         * *"The search configuration of P enables the display mode 'user drag on calendar option', so each row has a check
         * box and an arrow."* — the display mode of the list of what a press on the calendar could drag: each row wears the
         * box that checks it and the arrow whose pop-up says more about it. On in P's own context ([ContextDomain]).
         */
        val userDragOnCalendarOption: Boolean = false,
        /**
         * User 2026-12-01 (*"the second row of the list … must have a text on the left side saying 'hello world'"*), a
         * search configuration ([Setting.RowText]): **a text drawn at the left of one row of the list**, by its place.
         * Null: none.
         */
        val rowText: RowText? = null,
        /**
         * User 2026-12-09 (docs/general/window_row.md: *"in the default search configuration of a window A that is the added elements
         * list section … a search bar row at the top"*), a search configuration ([Setting.PinnedRows]): **the rows pinned at
         * the top of the list, in this order** — [PINNED_SEARCH_BAR] for the window's search bar, else a row's key ([keyOf]):
         * the left-side menu's page selector. Row 1 is the first of them. Without the bar's key the window has no bar.
         */
        val pinned: List<String> = DEFAULT_PINNED,
        /**
         * User 2026-12-09 (*"Types: … should be something like 'Types from row [2]: [type]'"*): **the row of the list each
         * filter starts at** ([fromRowOf]) — the types and the search text included. Absent: the first row after the pinned
         * ones, so a filter never takes the search bar's row off the list. The left-side menu's bar finds its page selector,
         * its row 2: "Search text from row 2".
         */
        val filtersFrom: Map<Setting, Int> = emptyMap(),
        /**
         * User rule 2026-11-27, a search configuration ([Setting.Size]): **the size a window of this context opens at**
         * ([WindowSize]) — read from the context's default alone ([ContextDomain.sizeOf]), never from a window's own
         * configuration, whose size is the one the user gave it on this device (`WindowPlacement`). Null: the code's.
         */
        val size: WindowSize? = null,
        /**
         * User rule 2026-11-25, a search configuration ([Setting.Entries]): *"one search configuration that basically just
         * set the elements in the right place"* — **the entries a menu lists, by id, in this order**; an entry the code
         * gives and this does not name is not listed. Empty: every entry the code gives, in its order.
         */
        val entries: List<String> = emptyList(),
        /**
         * User rule 2026-11-22, a search configuration ([Setting.RowLayout]): **what a row shows, in this order**
         * ([RowPart]) - a task row's since 2026-11-22, EVERY row's since 2026-11-29 (user: *"Why only tasks?"*): each row
         * draws the parts it has, in this order, and skips the others (an alarm has no path). Empty — the default — is the row as the tree draws it: the kind, the arrow, the title clipped
         * to its column, the path, the percentage, the minimum time, the categories. Given, the row is exactly these parts,
         * a title among them shown whole, and the rows scroll sideways together where they are wider than the list.
         */
        val rowLayout: List<RowPart> = emptyList(),
        /**
         * User rule 2026-10-11: **the actions section's own search bar**. It SORTS — inside each group of elements
         * (a macro group), the actions (the micro groups, each under its title) that answer it come first, the best
         * answer first ([actionSearchRank], [sortedByActionSearch]) — and takes nothing away, nor moves a group of
         * elements. Not [actionQuery], which is the configurations window's FILTER.
         */
        val actionSearch: String = "",
        /**
         * User rule 2026-10-11: the blocks checked in the "Blocks on the calendar" action ([CalendarBlock.id]) — each
         * stands under it with its start and end to edit. A block that is gone from the calendar is simply not shown.
         */
        val pickedBlocks: Set<String> = emptySet(),
        /**
         * User rule 2026-10-12: the timers checked in the "Lowest countdown" action of the group of several timers
         * ([AddedAction.TimerLowestCountdown], by id) — each stands under it with its run; none checked, the one with
         * the lowest countdown does. One no longer added is not shown.
         */
        val pickedTimers: Set<String> = emptySet(),
        /**
         * User rule 2026-10-12: the "Lowest countdown" action draws each timer it shows on ONE row — its countdown,
         * its buttons, Elapsed and when it ends side by side — instead of a block of three lines.
         */
        val compactTimers: Boolean = true,
        /**
         * User rule 2026-10-14, the timers' rule for the chronos: the chronos checked in the "Highest count" action of
         * the group of several chronos ([AddedAction.ChronoHighestCount], by id); none checked, the one with the highest
         * count stands under it. One no longer added is not shown.
         */
        val pickedChronos: Set<String> = emptySet(),
        /** Each chrono a chrono's run shows ("Run", "Highest count") on ONE row: its title, its count, its buttons. */
        val compactChronos: Boolean = false,
        /** The resilience action's period field ([AddedAction.TaskResilience]); null = the first kind it offers. */
        val resiliencePeriod: String? = null,
        /**
         * The calendar right-click this window was opened from ("add…", user rule 2026-10-01) — what the
         * calendar filter's "Set to the right-click" button sets its field to, and the button is offered only while
         * this is set. Null for a window that did not come from the calendar.
         */
        val calendarClickMillis: Long? = null,
        /**
         * User rule 2026-11-12: **this window's view of the calendar element** — the day its day selector took it to
         * (ISO, null = the day the window opened on), its display (null = the account's, [SchedulerState.calendarDayMode])
         * and what its calendar shows of the notifications and the actions (a [CalendarNotifications.WindowConfig], what
         * a calendar window held). A change of the window like any other: one History Unit, its Ctrl+Z.
         */
        val calendarDay: String? = null,
        val calendarDayMode: Boolean? = null,
        val calendarView: String = "",
        /** Where "Add to the calendar" lays the added elements, and until when ([Placement], user rule 2026-10-05). */
        val placement: Placement = Placement(),
        /**
         * The feature page the window belongs to (user rule 2026-10-18): blank for the Task Scheduler, [CLAUDE_LOGS_PAGE]
         * for the Claude Code logs. A window is drawn on its page alone; that is all this says of it.
         */
        val page: String = "",
        /**
         * User rule 2026-11-27: **the context the window was opened in** ([ContextDomain.CONTEXTS], [WINDOW_CONTEXTS]) —
         * what its search configurations' defaults are read from when it opens ([ContextDomain.opened]). Null: none.
         */
        val context: String? = null,
        /**
         * The Search window this one was opened from, by frame id (user rule 2026-10-18: *"the window that opens must be
         * linked to the previous Search window"*) — a row opened, an action's "New", "Search every element of the kind"…
         * Its tab stands beside that window's and it closes with it; null for a window opened from anywhere else.
         */
        val openedFrom: String? = null,
        /**
         * User rule 2026-11-02: the element this window comes from, by key: the one whose blank field under its children
         * opened it ([ElementTree.childSearchConfig]). "Add a parent" has a button that adds it.
         */
        val elementSource: String? = null,
        /**
         * User rule 2026-11-13: **the configurations of the Search windows drawn inside this one**, kept WITH it — so they
         * come back with the window after a restart, and a menu button's "Update" keeps them. Its ▾ windows at any depth
         * (`▾`, `▾▾`, `▾/sort`, `/actions▾`), a field's list (`/field:…`: "List of parents" and its parent distance)
         * and a drop-down's or a menu's list (`/list:<its name>`), each by its id without this window's and as stored
         * ([encode]); one that holds what it opens with is not kept. Local view state like the rest; not the search
         * ([searchConfigurations]).
         */
        val inside: Map<String, String> = emptyMap(),
        /**
         * User rule 2026-11-02: the search bar's **completion list** — what it offers, or null for none, the default
         * ([Completion], [completionOptions]).
         */
        val completion: Completion? = null,
        /**
         * User rule 2026-11-04: **only this page's types** — while on, the type selector offers the kinds of the window's
         * [page] alone ([FeaturePage.kinds]: the logs page's prompts, answers and reasoning chains) and the window searches
         * the checked ones among them ([searchedKinds]); [kinds] keeps what it holds of the others, back when it is off.
         * Off in what each page's Search button opens since 2026-11-26 ([pageDefaultConfig]); off in a configuration the
         * app builds for one element or kind, and in one stored before it existed, which then search as they did.
         */
        val pageTypesOnly: Boolean = false,
        /**
         * User rule 2026-11-04: **when each configuration of the window was last changed**, by the user, in epoch ms —
         * what the configurations tree's first node sorts by ([configurationTree], [withChanged]). Local-only like the
         * rest; not the search ([searchConfigurations]), so two windows are the same whatever they changed when.
         */
        val settingsChangedAt: Map<Setting, Long> = emptyMap(),
    ) {
        /** The kinds the type selector offers: the page's while [pageTypesOnly], else every kind. */
        val offeredKinds: List<Kind>
            get() = if (pageTypesOnly) FEATURE_PAGES.firstOrNull { it.id == page }?.kinds?.let { k -> Kind.entries.filter { it in k } } ?: Kind.entries else Kind.entries

        /**
         * The kinds the window searches: the checked ones among those offered ([pageTypesOnly]) — of a left-side menu's items
         * alone while "In the left-side menu of" is on ([Filters.menuOf]): it lists nothing else, so nothing else is read.
         */
        val searchedKinds: Set<Kind>
            get() = (if (pageTypesOnly) offeredKinds.filterTo(HashSet()) { it in kinds } else kinds)
                .let { k -> if (filters.menuOf != null) k.filterTo(HashSet()) { it == Kind.MenuItem } else k }

        /**
         * Whether the window needs `App`'s windows: the window kind is searched, or a window is added — or the history
         * units are, whose "Made in window" and "Changed element" fields pick a window among them (anomaly 2026-11-22:
         * *"there is nothing appearing under it"* — handed no windows, the field had none to offer).
         */
        val readsWindows: Boolean
            get() = searchedKinds.let { k -> Kind.Window in k || Kind.Shortcut in k || Kind.HistoryUnit in k } ||
                (added + filters.includedElements).any { it.startsWith(Kind.Window.name + "/") || it.startsWith(Kind.Shortcut.name + "/") }

        /** JSON, every field optional, so a later build's extra filter is ignored rather than fatal. */
        fun encode(): String =
            configJson.encodeToString(
                StoredConfig.serializer(),
                StoredConfig(
                    query = query,
                    kinds = Kind.entries.filter { it in kinds }.map { it.name },
                    taskInTree = filters.taskInTree.name,
                    taskTreeRoot = filters.taskTreeRoot.name,
                    taskSchedulable = filters.taskSchedulable.name,
                    taskCategory = filters.taskCategory?.value,
                    hasCategory = filters.hasCategory.name,
                    addedIn = filters.addedIn,
                    // Off where its context has it on is written "" ("off"), absent being "the context's" (a section stored
                    // before 2026-12-05).
                    actionsOf = filters.actionsOf ?: "".takeIf { context?.let { windowContextDefaults[it]?.filters?.actionsOf } != null },
                    // Always written: "" is off (the menu's default has it on).
                    menuOf = filters.menuOf ?: "",
                    optionsOf = filters.optionsOf ?: "",
                    pickable = filters.pickable,
                    notIncludedInOthers = filters.notIncludedInOthers,
                    pinned = pinned,
                    filtersFrom = filtersFrom.entries.sortedBy { it.key.ordinal }.associate { it.key.name to it.value },
                    addedInWindows = filters.addedInWindows.takeIf { it.isNotEmpty() }?.let { t -> AddedWindowTrait.entries.filter { it in t }.map { it.name } },
                    categoryHasRules = filters.categoryHasRules.name,
                    periodOrigin = filters.periodOrigin.name,
                    periodDrawing = filters.periodDrawing?.name,
                    periodResilience = filters.periodResilience.name,
                    periodResilienceTask = filters.periodResilienceTask?.value,
                    alarmState = filters.alarmState.name,
                    alarmDays = filters.alarmDays.sortedBy { it.isoDayNumber }.map { it.isoDayNumber },
                    datedOnDays = filters.datedOnDays.sortedBy { it.isoDayNumber }.map { it.isoDayNumber },
                    datedFromMillis = filters.datedFrom,
                    datedUntilMillis = filters.datedUntil,
                    checkedOnDays = filters.checkedOnDays.sortedBy { it.isoDayNumber }.map { it.isoDayNumber },
                    lettersIn = filters.lettersIn.takeIf { it != LETTERS_IN_NAME },
                    letters = filters.letters.entries.sortedBy { it.key }.associate { it.key to it.value.toString() },
                    rowsListedFrom = filters.rowsListedFrom,
                    rowsListedUntil = filters.rowsListedUntil,
                    rowsListedOf = filters.rowsListedOf.takeIf { it != ROWS_LISTED_ITSELF },
                    arrowCategories = filters.arrowCategories.sorted(),
                    timerState = filters.timerState.name,
                    chronoState = filters.chronoState.name,
                    quotaRepeats = filters.quotaRepeats.name,
                    reminderRepeats = filters.reminderRepeats.name,
                    historyCategory = filters.historyCategory?.name,
                    historyWindow = filters.historyWindow?.name,
                    historyUndone = filters.historyUndone.name,
                    historyEngine = filters.historyEngine.name,
                    historyChangedKinds = Kind.entries.filter { it in filters.historyChangedKinds }.map { it.name },
                    historyChangedElement = filters.historyChangedElement,
                    windowChanges = WindowChange.entries.filter { it in filters.windowChanges }.map { it.name },
                    relationSection = filters.relationSection?.name,
                    shortcutRebound = filters.shortcutRebound.name,
                    windowStatus = filters.windowStatus?.name,
                    windowDevice = filters.windowDevice?.name,
                    windowDuplicates = filters.windowDuplicates.name,
                    windowListedKinds = Kind.entries.filter { it in filters.windowListedKinds }.map { it.name },
                    historyMadeInWindow = filters.historyMadeInWindow,
                    sortMethods = sorts.map { StoredSortMethod(it.kind?.name, it.key.name, it.descending) },
                    sortFollowsDefault = sortFollowsDefault,
                    taskOnCalendar = filters.taskOnCalendar.name,
                    taskBoxesFromMillis = filters.taskBoxesFrom,
                    taskBoxesUntilMillis = filters.taskBoxesUntil,
                    periodOnCalendar = filters.periodOnCalendar.name,
                    periodBoxesFromMillis = filters.periodBoxesFrom,
                    periodBoxesUntilMillis = filters.periodBoxesUntil,
                    added = added,
                    addedFor = addedFor,
                    actionQuery = actionQuery,
                    toggledActionRows = toggledActionRows.sorted(),
                    pinnedActionRow = pinnedActionRow,
                    pinOpenedRows = pinOpenedRows.sorted(),
                    barInEditMode = barInEditMode,
                    checkBoxes = checkBoxes,
                    pinWhen = pinWhen.map { StoredPinWhen(it.action.name, it.kind.name, it.count) },
                    actionsGrouped = actionsGrouped,
                    actionsExpanded = actionsExpanded,
                    showExpandedChildren = showExpandedChildren,
                    navigationTree = navigationTree,
                    categoryTree = categoryTree,
                    categoryOrder = categoryOrder,
                    expandInPopup = expandInPopup,
                    actionSearchSortsOnly = actionSearchSortsOnly,
                    menuCustomizing = menuCustomizing,
                    arranged = arranged,
                    dropButtons = dropButtons,
                    addedListMode = addedListMode,
                    clickAdds = clickAdds,
                    buttonFollowsExpansion = buttonFollowsExpansion,
                    separators = separators,
                    rightClickChecksAlone = rightClickChecksAlone,
                    userDragOnCalendarOption = userDragOnCalendarOption,
                    rowTextAt = rowText?.row,
                    rowText = rowText?.text,
                    sizeWidthDp = size?.widthDp,
                    sizeHeightDp = size?.heightDp,
                    sizeMaxWidthPercent = size?.maxWidthPercent,
                    sizeMaxHeightPercent = size?.maxHeightPercent,
                    entries = entries,
                    rowLayout = rowLayout.map { it.name },
                    actionSearch = actionSearch,
                    pickedBlocks = pickedBlocks.sorted(),
                    pickedTimers = pickedTimers.sorted(),
                    compactTimers = compactTimers,
                    pickedChronos = pickedChronos.sorted(),
                    compactChronos = compactChronos,
                    resiliencePeriod = resiliencePeriod,
                    calendarAddOn = filters.calendarAddOn,
                    calendarAddAtMillis = filters.calendarAddAtMillis,
                    calendarAddKeeping = filters.calendarAddKeeping,
                    calendarAtOn = filters.calendarAtOn,
                    calendarAtMillis = filters.calendarAtMillis,
                    notificationsSinceMillis = filters.notificationsSinceMillis,
                    notificationSources = NotificationSource.entries.filter { it in filters.notificationSources }.map { it.name },
                    calendarClickMillis = calendarClickMillis,
                    calendarDay = calendarDay,
                    calendarDayMode = calendarDayMode,
                    calendarView = calendarView,
                    blocksOf = filters.blocksOf.sorted(),
                    excludedElements = filters.excludedElements.sorted(),
                    includedElements = filters.includedElements.sorted(),
                    noParentOfKinds = Kind.entries.filter { it in filters.noParentOfKinds }.map { it.name },
                    parentsOf = filters.parentsOf.sorted(),
                    childrenOf = filters.childrenOf.sorted(),
                    changedFromMillis = filters.changedFrom,
                    changedUntilMillis = filters.changedUntil,
                    involvementOf = filters.involvementOf.sorted(),
                    parentDistance = filters.parentDistance,
                    searchIn = SearchField.entries.filter { it in filters.searchIn }.map { it.name }.takeIf { filters.searchIn != DEFAULT_SEARCH_IN },
                    searchChildren = filters.searchChildren,
                    childSearchIn = SearchField.entries.filter { it in filters.childSearchIn }.map { it.name }.takeIf { filters.childSearchIn != DEFAULT_SEARCH_IN },
                    childDistance = filters.childDistance,
                    placeStartMillis = placement.startMillis,
                    placeEndByDelta = placement.endByDelta,
                    placeStatedLengthMillis = placement.lengthMillis,
                    placeStatedOverMillis = placement.lengthOverMillis,
                    placeEndMillis = placement.endMillis,
                    placeNewTasks = placement.newTasks.takeIf { it != 1 },
                    page = page,
                    context = context,
                    openedFrom = openedFrom,
                    elementSource = elementSource,
                    inside = inside,
                    completion = completion?.name,
                    pageTypesOnly = pageTypesOnly,
                    settingsChangedAt = settingsChangedAt.mapKeys { it.key.name },
                    matchCase = filters.matchCase,
                    wholeWord = filters.wholeWord,
                    regex = filters.regex,
                    extraQueries = extraQueries,
                    queryFormula = queryFormula,
                    claudeProject = filters.claudeProject,
                    claudeFromMillis = filters.claudeFrom,
                    claudeUntilMillis = filters.claudeUntil,
                ),
            )

        companion object {
            /**
             * [encode]'s reverse, or null for nothing stored. Also reads the first stored shape (a line of kind
             * names, then the query), which predates the filters. A kind or a value this build does not know is
             * dropped to its default rather than failing the whole configuration.
             */
            fun decode(text: String?): Config? {
                if (text == null) return null
                if (!text.startsWith("{")) {
                    val lines = text.split('\n', limit = 2)
                    return Config(query = lines.getOrElse(1) { "" }, kinds = kindsNamed(lines[0].split(',')))
                }
                val stored = runCatching { configJson.decodeFromString(StoredConfig.serializer(), text) }.getOrNull()
                    ?: return null
                return Config(
                    query = stored.query,
                    // User 2026-12-09: an older build's list of given entries kept them under "Types: option" (or "integer"), which
                    // said nothing true of them: its rows are now its "Entries of its field"'s, no type set.
                    kinds = if (stored.optionsOf == null && stored.kinds.toSet() in LEGACY_TYPE_ONLY) Kind.entries.toSet() else kindsNamed(stored.kinds),
                    filters = Filters(
                        taskInTree = enumNamed(stored.taskInTree, Tri.Any),
                        taskTreeRoot = enumNamed(stored.taskTreeRoot, Tri.Any),
                        taskSchedulable = enumNamed(stored.taskSchedulable, Tri.Any),
                        taskCategory = stored.taskCategory?.let { CategoryId(it) },
                        // Since 2026-11-29 about every type: one written as the tasks' alone reads the same of a task.
                        hasCategory = enumNamed(stored.hasCategory ?: stored.taskHasCategory, Tri.Any),
                        addedIn = stored.addedIn,
                        // Absent (stored before 2026-12-05): what the window's context gives - an actions section: "this window".
                        actionsOf = stored.actionsOf.let { a ->
                            if (a == null) stored.context?.let { windowContextDefaults[it]?.filters?.actionsOf } else a.takeIf { it.isNotEmpty() }
                        },
                        // Absent (stored before 2026-12-09): no menu's — the left-side menu's own is healed where it is read
                        // ([healedLateralMenu]).
                        menuOf = stored.menuOf?.takeIf { it.isNotEmpty() },
                        // Absent (before 2026-12-09): a drop-down's, said by the only types an older build kept its entries under
                        // ("Types: option", "integer", the md link picker's two) — they come from its field; none for any other.
                        optionsOf = stored.optionsOf?.takeIf { it.isNotEmpty() }
                            ?: OPTIONS_OF_CALLER.takeIf { stored.optionsOf == null && stored.kinds.toSet() in LEGACY_ENTRY_KINDS },
                        pickable = stored.pickable,
                        notIncludedInOthers = stored.notIncludedInOthers,
                        addedInWindows = stored.addedInWindows.orEmpty().mapNotNullTo(LinkedHashSet()) { name -> AddedWindowTrait.entries.firstOrNull { it.name == name } },
                        categoryHasRules = enumNamed(stored.categoryHasRules, Tri.Any),
                        periodOrigin = enumNamed(stored.periodOrigin, PeriodOrigin.Any),
                        periodDrawing = stored.periodDrawing?.let { name -> PeriodDrawing.entries.firstOrNull { it.name == name } },
                        periodResilience = enumNamed(stored.periodResilience, ResilienceLevel.Any),
                        periodResilienceTask = stored.periodResilienceTask?.let(::TaskId),
                        alarmState = enumNamed(stored.alarmState, AlarmState.Any),
                        alarmDays = stored.alarmDays.mapNotNull { n -> DayOfWeek.entries.firstOrNull { it.isoDayNumber == n } }
                            .toSet(),
                        datedFrom = stored.datedFromMillis,
                        datedUntil = stored.datedUntilMillis,
                        datedOnDays = stored.datedOnDays.mapNotNull { n -> DayOfWeek.entries.firstOrNull { it.isoDayNumber == n } }
                            .toSet(),
                        checkedOnDays = stored.checkedOnDays.mapNotNull { n -> DayOfWeek.entries.firstOrNull { it.isoDayNumber == n } }
                            .toSet(),
                        lettersIn = stored.lettersIn?.takeIf { it in LETTERS_IN_OPTIONS } ?: LETTERS_IN_NAME,
                        letters = stored.letters.mapNotNull { (at, letter) -> letter.firstOrNull()?.takeIf { at in 1..LETTER_PLACES }?.let { at to it } }.toMap(),
                        // New 2026-12-01: absent from an older build's = any number of rows, any ▾ category.
                        rowsListedFrom = stored.rowsListedFrom?.coerceAtLeast(0),
                        rowsListedUntil = stored.rowsListedUntil?.coerceAtLeast(0),
                        rowsListedOf = stored.rowsListedOf?.takeIf { it in ROWS_LISTED_OPTIONS } ?: ROWS_LISTED_ITSELF,
                        arrowCategories = stored.arrowCategories.filterTo(LinkedHashSet()) { it.isNotBlank() },
                        timerState = enumNamed(stored.timerState, TimerState.Any),
                        chronoState = enumNamed(stored.chronoState, TimerState.Any),
                        quotaRepeats = enumNamed(stored.quotaRepeats, Tri.Any),
                        reminderRepeats = enumNamed(stored.reminderRepeats, ReminderRepeats.Any),
                        historyCategory = HistoryCategory.entries.firstOrNull { it.name == stored.historyCategory },
                        historyWindow = HistoryWindow.entries.firstOrNull { it.name == stored.historyWindow },
                        historyUndone = enumNamed(stored.historyUndone, Tri.Any),
                        historyEngine = enumNamed(stored.historyEngine, Tri.Any),
                        historyChangedKinds = kindsNamed(stored.historyChangedKinds).filterTo(HashSet()) { it in HISTORY_CHANGED_KINDS },
                        historyChangedElement = stored.historyChangedElement?.takeIf { it.isNotBlank() },
                        windowChanges = stored.windowChanges.mapNotNullTo(HashSet()) { n -> WindowChange.entries.firstOrNull { it.name == n } },
                        relationSection =
                            TaskRelationsDomain.Section.entries.firstOrNull { it.name == stored.relationSection },
                        shortcutRebound = enumNamed(stored.shortcutRebound, Tri.Any),
                        windowStatus = WindowStatus.entries.firstOrNull { it.name == stored.windowStatus },
                        windowDevice = WindowDevice.entries.firstOrNull { it.name == stored.windowDevice },
                        windowDuplicates = enumNamed(stored.windowDuplicates, WindowDuplicates.Shown),
                        windowListedKinds = kindsNamed(stored.windowListedKinds),
                        historyMadeInWindow = stored.historyMadeInWindow?.takeIf { it.isNotBlank() },
                        taskOnCalendar = enumNamed(stored.taskOnCalendar, Tri.Any),
                        // A day an older build stored is that day's first instant ("from") or its last ("until").
                        taskBoxesFrom = stored.taskBoxesFromMillis ?: dayStart(stored.taskBoxesFrom),
                        taskBoxesUntil = stored.taskBoxesUntilMillis ?: dayEnd(stored.taskBoxesUntil),
                        periodOnCalendar = enumNamed(stored.periodOnCalendar, Tri.Any),
                        periodBoxesFrom = stored.periodBoxesFromMillis ?: dayStart(stored.periodBoxesFrom),
                        periodBoxesUntil = stored.periodBoxesUntilMillis ?: dayEnd(stored.periodBoxesUntil),
                        calendarAddOn = stored.calendarAddOn,
                        matchCase = stored.matchCase,
                        wholeWord = stored.wholeWord,
                        regex = stored.regex,
                        calendarAddAtMillis = stored.calendarAddAtMillis,
                        calendarAddKeeping = stored.calendarAddKeeping,
                        calendarAtOn = stored.calendarAtOn,
                        calendarAtMillis = stored.calendarAtMillis,
                        notificationsSinceMillis = stored.notificationsSinceMillis,
                        notificationSources =
                            NotificationSource.entries.filterTo(HashSet()) { it.name in stored.notificationSources },
                        blocksOf = stored.blocksOf.toSet(),
                        excludedElements = stored.excludedElements.toSet(),
                        includedElements = stored.includedElements.toSet(),
                        noParentOfKinds = kindsNamed(stored.noParentOfKinds),
                        parentsOf = stored.parentsOf.toSet(),
                        childrenOf = stored.childrenOf.toSet(),
                        changedFrom = stored.changedFromMillis,
                        changedUntil = stored.changedUntilMillis,
                        involvementOf = stored.involvementOf.toSet(),
                        parentDistance = stored.parentDistance.coerceAtLeast(PARENT_DISTANCE_HIGHEST),
                        searchIn = stored.searchIn?.let { names -> SearchField.entries.filterTo(HashSet()) { it.name in names } } ?: DEFAULT_SEARCH_IN,
                        searchChildren = stored.searchChildren,
                        childSearchIn = stored.childSearchIn?.let { names -> SearchField.entries.filterTo(HashSet()) { it.name in names } } ?: DEFAULT_SEARCH_IN,
                        childDistance = stored.childDistance.coerceAtLeast(CHILD_DISTANCE_ANY),
                        claudeProject = stored.claudeProject,
                        claudeFrom = stored.claudeFromMillis,
                        claudeUntil = stored.claudeUntilMillis,
                    ),
                    sorts = sortMethodsNamed(stored.sortMethods ?: legacySortMethods(stored)),
                    sortFollowsDefault = stored.sortFollowsDefault,
                    // Heals the index-shaped history-unit keys of builds before 2026-10-03 ([historyUnitId]): an
                    // index named whichever unit had shifted into it, so the key no longer means what was added.
                    added = stored.added.distinct().filterNot(::isLegacyHistoryUnitKey),
                    addedFor = stored.addedFor,
                    actionQuery = stored.actionQuery,
                    // The retracted groups an older build kept ([Stored.collapsedActionGroups]) were open by default:
                    // read as rows toggled from today's default (closed), they would open what was closed. Dropped.
                    toggledActionRows = stored.toggledActionRows.toSet(),
                    pinnedActionRow = stored.pinnedActionRow,
                    pinOpenedRows = stored.pinOpenedRows.toSet(),
                    // New 2026-12-09: absent from an older build's = the default (an md element alone pins its text); a
                    // rule naming an action or a type this build does not know is dropped.
                    barInEditMode = stored.barInEditMode,
                    checkBoxes = stored.checkBoxes,
                    pinWhen = stored.pinWhen?.mapNotNull { rule ->
                        val action = AddedAction.entries.firstOrNull { it.name == rule.action } ?: return@mapNotNull null
                        val kind = Kind.entries.firstOrNull { it.name == rule.kind } ?: return@mapNotNull null
                        PinWhen(action, kind, rule.count?.takeIf { it >= 1 })
                    } ?: DEFAULT_PIN_WHEN,
                    actionsGrouped = stored.actionsGrouped,
                    actionsExpanded = stored.actionsExpanded,
                    showExpandedChildren = stored.showExpandedChildren,
                    // Absent (stored before 2026-11-27): what the window's context gives ([CONFIGURATION_TREE_CONTEXT]: on).
                    navigationTree = stored.navigationTree ?: stored.context?.let { windowContextDefaults[it]?.navigationTree } ?: false,
                    categoryTree = stored.categoryTree,
                    categoryOrder = stored.categoryOrder,
                    expandInPopup = stored.expandInPopup,
                    actionSearchSortsOnly = stored.actionSearchSortsOnly,
                    menuCustomizing = stored.menuCustomizing,
                    arranged = stored.arranged,
                    dropButtons = stored.dropButtons,
                    addedListMode = stored.addedListMode ?: false,
                    // Absent (stored before 2026-12-05): what the window's context gives ([CALENDAR_ADD_CONTEXT]: on).
                    clickAdds = stored.clickAdds ?: stored.context?.let { windowContextDefaults[it]?.clickAdds } ?: false,
                    buttonFollowsExpansion = stored.buttonFollowsExpansion,
                    separators = stored.separators,
                    rightClickChecksAlone = stored.rightClickChecksAlone,
                    // New 2026-12-20: absent from an older build's = off.
                    userDragOnCalendarOption = stored.userDragOnCalendarOption,
                    // New 2026-12-01: absent from an older build's = no text; a place under 1 or a blank text is none.
                    rowText = stored.rowText?.takeIf { it.isNotBlank() }?.let { text -> stored.rowTextAt?.takeIf { it >= 1 }?.let { RowText(it, text) } },
                    // New 2026-12-09: absent from an older build's = the bar's row alone; each key once.
                    pinned = stored.pinned?.filter { it.isNotBlank() }?.distinct() ?: DEFAULT_PINNED,
                    filtersFrom = stored.filtersFrom.mapNotNull { (name, row) ->
                        Setting.entries.firstOrNull { it.name == name }?.takeIf { row >= 1 }?.let { it to row }
                    }.toMap(),
                    size = WindowSize.of(stored.sizeWidthDp, stored.sizeHeightDp, stored.sizeMaxWidthPercent, stored.sizeMaxHeightPercent),
                    entries = healedEntries(stored.entries),
                    rowLayout = RowPart.decode(stored.rowLayout),
                    actionSearch = stored.actionSearch,
                    pickedBlocks = stored.pickedBlocks.toSet(),
                    pickedTimers = stored.pickedTimers.toSet(),
                    compactTimers = stored.compactTimers,
                    pickedChronos = stored.pickedChronos.toSet(),
                    compactChronos = stored.compactChronos,
                    resiliencePeriod = stored.resiliencePeriod,
                    calendarClickMillis = stored.calendarClickMillis,
                    calendarDay = stored.calendarDay,
                    calendarDayMode = stored.calendarDayMode,
                    calendarView = stored.calendarView,
                    placement = Placement(
                        startMillis = stored.placeStartMillis,
                        endByDelta = stored.placeEndByDelta,
                        // The builds before 2026-10-19 wrote `placeLengthMillis` whether stated or not (1 hour then),
                        // so it is not read: the added elements' own length stands until one is stated anew.
                        lengthMillis = stored.placeStatedLengthMillis?.takeIf { it > 0L },
                        lengthOverMillis = stored.placeStatedOverMillis,
                        endMillis = stored.placeEndMillis,
                        newTasks = (stored.placeNewTasks ?: 1).coerceIn(1, MAX_NEW_TASKS),
                    ),
                    page = stored.page,
                    context = stored.context,
                    openedFrom = stored.openedFrom,
                    elementSource = stored.elementSource,
                    // The ▾ tree has no "General" node since 2026-11-14: what its pop-up kept names no window any more.
                    inside = stored.inside.filterKeys { RETIRED_GENERAL_POPUP !in it },
                    completion = Completion.entries.firstOrNull { it.name == stored.completion },
                    pageTypesOnly = stored.pageTypesOnly,
                    extraQueries = stored.extraQueries,
                    queryFormula = stored.queryFormula,
                    settingsChangedAt = stored.settingsChangedAt.mapNotNull { (name, at) -> Setting.entries.firstOrNull { it.name == name }?.let { it to at } }.toMap(),
                )
            }

            /**
             * The stored methods this build can read, in order: one naming a kind or a key it does not know, or a
             * key its kind does not offer, is dropped — the rest keep their order — and so is a repeat.
             */
            /**
             * The first sorting shape (2026-09-25, `14e11c8`): one whole-list sort (`sort`, absent = relevance)
             * and one sort per kind (`kindSorts`), each kind's applied beneath the whole list's. As a list: the
             * whole-list method dominant, the kinds' below it. Nothing stored at all is the default list.
             */
            private fun legacySortMethods(stored: StoredConfig): List<StoredSortMethod> =
                listOf(StoredSortMethod(null, stored.sort ?: SortKey.Relevance.name, stored.sortDescending)) +
                    Kind.entries.mapNotNull { kind ->
                        stored.kindSorts[kind.name]?.let {
                            StoredSortMethod(kind.name, it.key ?: SortKey.Relevance.name, it.descending)
                        }
                    }

            private fun sortMethodsNamed(stored: List<StoredSortMethod>): List<SortMethod> =
                stored.mapNotNull { method ->
                    // Before 2026-10-30 the logs' date was one method per kind: each is the one date about every row.
                    if (method.key in LEGACY_LOG_DATE_KEYS) return@mapNotNull SortMethod(null, SortKey.Date, method.descending)
                    val kind =
                        if (method.kind == null) null else Kind.entries.firstOrNull { it.name == method.kind } ?: return@mapNotNull null
                    val key = sortKeysOf(kind).firstOrNull { it.name == method.key } ?: return@mapNotNull null
                    SortMethod(kind, key, method.descending)
                }.distinctBy { it.kind to it.key }

            private val LEGACY_LOG_DATE_KEYS = setOf("PromptDate", "AnswerDate", "ReasoningDate")

            private fun kindsNamed(names: List<String>): Set<Kind> =
                names.mapNotNull { name -> Kind.entries.firstOrNull { it.name == name } }.toSet()

            private inline fun <reified E : Enum<E>> enumNamed(name: String?, default: E): E =
                enumValues<E>().firstOrNull { it.name == name } ?: default

            /** An ISO date (2026-09-27), or null: for nothing stored and for what does not parse alike. */
            private fun dateNamed(text: String?): LocalDate? = text?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

            private fun dayStart(text: String?): Long? =
                dateNamed(text)?.atStartOfDayIn(TimeZone.currentSystemDefault())?.toEpochMilliseconds()

            private fun dayEnd(text: String?): Long? =
                dateNamed(text)?.plus(1, DateTimeUnit.DAY)?.atStartOfDayIn(TimeZone.currentSystemDefault())?.toEpochMilliseconds()
        }
    }

    /**
     * What a configurations window keeps of its own: the Search window it is of ([target]), and the Added elements
     * configurations window's types and switch. Local-only view state, kept like [Config]. (2026-11-22: the Search
     * configurations window by group and type is gone — that window is the ▾ tree's, `ConfigurationTreeWindow` — and
     * with it what only it read: its bar, its frozen kinds, its retracted groups, its pages. An older payload's are
     * read past.)
     */
    data class ConfigurationSearch(
        val kinds: Set<Kind> = Kind.entries.toSet(),
        val onlyResultKinds: Boolean = false,
        /**
         * The frame id of the Search window whose configurations this window lists and edits — the original's
         * (`Search`) or a copy's (`Search#2`): the one whose button opened it. Each Search window has its own.
         */
        val target: String = "Search",
    ) {
        fun encode(): String =
            configJson.encodeToString(
                StoredConfigurationSearch.serializer(),
                StoredConfigurationSearch(
                    Kind.entries.filter { it in kinds }.map { it.name }, onlyResultKinds, target,
                    logKindsKnown = true,
                ),
            )

        companion object {
            fun decode(text: String?): ConfigurationSearch? {
                if (text == null) return null
                val stored =
                    runCatching { configJson.decodeFromString(StoredConfigurationSearch.serializer(), text) }.getOrNull()
                        ?: return null
                val kinds = stored.kinds.mapNotNull { name -> Kind.entries.firstOrNull { it.name == name } }.toSet()
                return ConfigurationSearch(
                    // Anomaly 2026-10-31 (*"I don't see the project selector"*): "every kind" written before the logs' kinds
                    // existed lacks them, which hid their section for good. A kind cannot have been unchecked before it was.
                    if (stored.logKindsKnown || kinds.isEmpty()) kinds else kinds + CLAUDE_KINDS,
                    stored.onlyResultKinds,
                    stored.target,
                )
            }
        }
    }

    /** "Any", "yes" or "no" — a filter that can also be left off. */
    enum class Tri(val label: String) { Any("any"), Yes("yes"), No("no") }

    /**
     * User request 2026-11-28 (walked: *"the tasks I deleted"*): "In a task tree"'s choices as drawn — its "no" says
     * what such a task is, so a new user recognizes it, and the ▾'s bar finds it by those words. User rule 2026-12-01:
     * such a task is NOT deleted ("deleted would mean the user removed the id of the task from anywhere in the db") — it
     * was taken out of every tree, and is still laid on the calendar; a deleted one is listed nowhere.
     */
    fun taskInTreeLabel(choice: Tri): String = if (choice == Tri.No) "no (taken out of every tree)" else choice.label

    /** User request 2026-11-28: the spans "Dated from"'s drop-down fills both bounds with ([datedRangeOf]). */
    enum class DatedRange(val label: String, val days: Int, val endsDaysAgo: Int) {
        Today("today", 1, 0),
        Yesterday("yesterday", 1, 1),
        Last7Days("last 7 days", 7, 0),
        Last30Days("last 30 days", 30, 0),
    }

    /**
     * The bounds [range] fills "Dated from" and "Dated until" with at [nowMillis]: from the start of its first day to the last
     * millisecond of its last, on [timeZone]'s days. Fixed instants, stored as such — the list never re-reads the clock.
     */
    fun datedRangeOf(range: DatedRange, nowMillis: Long, timeZone: TimeZone): Pair<Long, Long> {
        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
        val last = today.plus(-range.endsDaysAgo, DateTimeUnit.DAY)
        val first = last.plus(-(range.days - 1), DateTimeUnit.DAY)
        return first.atStartOfDayIn(timeZone).toEpochMilliseconds() to last.plus(1, DateTimeUnit.DAY).atStartOfDayIn(timeZone).toEpochMilliseconds() - 1
    }

    /**
     * The "Default periods" filter: whether a restrictive period is one the app ships (named by its fixed id,
     * `PeriodKinds.isUserDefined` false) or one of the account's own. Stored by the entries' names, which are kept as
     * they were under the filter's first label ("Origin": built-in / yours).
     */
    enum class PeriodOrigin(val label: String) { Any("any"), BuiltIn("yes (the app's)"), Yours("no (yours)") }

    /**
     * How much resilience a task has to a period, as the period filter asks it ([Filters.periodResilience]): none (the
     * period refuses the task), some (it may run there, at whatever share), or all of it (the period leaves it be).
     */
    enum class ResilienceLevel(val label: String) {
        Any("any"), None("none (0 %)"), Some("some (above 0 %)"), Full("full (100 %)");

        fun holds(resilience: Double): Boolean =
            when (this) {
                Any -> true
                None -> resilience <= 0.0
                Some -> resilience > 0.0
                Full -> resilience >= 1.0
            }
    }

    enum class AlarmState(val label: String) { Any("any"), On("on"), Off("off") }

    enum class TimerState(val label: String) { Any("any"), Idle("idle"), Running("running"), Paused("paused") }

    enum class ReminderRepeats(val label: String) { Any("any"), OneOff("one-off"), Repeating("repeating") }

    /**
     * The per-kind filters of the Search window, which the Configuration Search window edits. Every one has an
     * "any" value, and a filter of a kind applies to that kind's rows only — so the defaults filter nothing.
     */
    data class Filters(
        val taskInTree: Tri = Tri.Any,
        /**
         * User rule 2026-11-14 (use case: *"display all the root cells of every tree"*): only the tasks that are the root of
         * a tree — one standing directly under the global root ([treeRootsByTask], [TaskResult.treeRoots]) — or none of them.
         */
        val taskTreeRoot: Tri = Tri.Any,
        /**
         * PRD §9's *schedulable*: a task the scheduler may place — a leaf (no sub-task) that still lives in the tree
         * ([SchedulerDomain.isPlaceableTask], the predicate "start this task now" asks too).
         */
        val taskSchedulable: Tri = Tri.Any,
        /** Null = any category. */
        val taskCategory: CategoryId? = null,
        /**
         * User request 2026-11-28 (walked: *"the tasks with no category"*): Yes, only the elements carrying a category; No,
         * those with none. Since 2026-11-29 about EVERY type (walked: *"every row the user gave a custom category"*): a
         * category is carried by being its child ([ElementTree.parentIndex]), a task's and any other element's alike.
         */
        val hasCategory: Tri = Tri.Any,
        val categoryHasRules: Tri = Tri.Any,
        val periodOrigin: PeriodOrigin = PeriodOrigin.Any,
        /**
         * User rule 2026-10-11 (*"filter to only periods that have the drawing …"*): only the periods drawn this way
         * ([PeriodKindConfig.drawing], the period's own). Null = any.
         */
        val periodDrawing: PeriodDrawing? = null,
        /**
         * User rule 2026-10-11 (*"filter to only periods that have … resilience to …"*): only the periods
         * [periodResilienceTask] has this much resilience to ([ResilienceLevel], the task's
         * [org.example.project.scheduler.model.Task.resilienceFor]). Says nothing until both are given.
         */
        val periodResilience: ResilienceLevel = ResilienceLevel.Any,
        val periodResilienceTask: TaskId? = null,
        val alarmState: AlarmState = AlarmState.Any,
        /** Empty = any day; else the alarm rings on at least one of them. */
        val alarmDays: Set<DayOfWeek> = emptySet(),
        /** User rule 2026-11-27: empty = any; else only the rows dated ([dateOf]) on one of these weekdays. */
        val datedOnDays: Set<DayOfWeek> = emptySet(),
        /**
         * User request 2026-11-28 (walked: *"what I changed yesterday"*): only the rows dated ([dateOf]) in
         * `[datedFrom, datedUntil]`; a null bound asks nothing on its side, both null = any.
         */
        val datedFrom: Long? = null,
        val datedUntil: Long? = null,
        /** User request 2026-11-28: empty = any; else only the rows whose check box was checked on one of these weekdays ([checksOf]). */
        val checkedOnDays: Set<DayOfWeek> = emptySet(),
        /**
         * User request 2026-11-28 (*"the 3rd row has a title that starts with d and the 5th letter is h"*, walked as a new
         * user would): which text "Letters at places" reads ([LETTERS_IN_OPTIONS]) - a row's name, its id, or a context's
         * row N of its list ([contextRowFacts]).
         */
        val lettersIn: String = LETTERS_IN_NAME,
        /** User request 2026-11-28: empty = any; else only the rows whose [lettersIn] text has each letter at its place (1 = first), any case. */
        val letters: Map<Int, Char> = emptyMap(),
        /**
         * User 2026-12-01 (*"A would show between 3 and 54 rows if it was open right now"*), "Rows it lists": only the
         * contexts whose list ([rowsListedOf]: its own, or the one its ▾ opens from) holds from [rowsListedFrom] to
         * [rowsListedUntil] rows now ([contextRows]). Both null: any.
         */
        val rowsListedFrom: Int? = null,
        val rowsListedUntil: Int? = null,
        val rowsListedOf: String = ROWS_LISTED_ITSELF,
        /**
         * User 2026-12-01 (*"the list that has a 'pizza' context as the down arrow"*): only the contexts whose ▾ is given one
         * of these categories (their keys); empty = any.
         */
        val arrowCategories: Set<String> = emptySet(),
        val timerState: TimerState = TimerState.Any,
        /** A chrono is idle, running or paused like a timer — the same filter, over its own rows. */
        val chronoState: TimerState = TimerState.Any,
        /** User rule 2026-10-03: the quotas that repeat, or the ones that do not. */
        val quotaRepeats: Tri = Tri.Any,
        val reminderRepeats: ReminderRepeats = ReminderRepeats.Any,
        /** Null = any category (PRD §5's stacks: edit, selection, calendar, main, window navigation). */
        val historyCategory: HistoryCategory? = null,
        /** Null = any window the unit was made in. */
        val historyWindow: HistoryWindow? = null,
        /** Yes = undone on its device (still redoable there). */
        val historyUndone: Tri = Tri.Any,
        /**
         * User rule 2026-10-06: Yes = only what the SCHEDULER ENGINE produced — each new set of rules it found
         * ([schedulerRunId]). It is a choice of "Made in" ([madeIn]), beside the windows: the engine is where those
         * rows were made. (No = only the units made in a window; no control sets it.)
         */
        val historyEngine: Tri = Tri.Any,
        /**
         * Empty = any: else the unit changed an element of one of these kinds ([HISTORY_CHANGED_KINDS],
         * [org.example.project.scheduler.state.changedElements]) — several can be checked.
         */
        val historyChangedKinds: Set<Kind> = emptySet(),
        /**
         * Null = any: else the unit changed this element, by its Search key ([keyOf], `Alarm/alarm-3`). A key, so an
         * element deleted since is still one to look for.
         */
        val historyChangedElement: String? = null,
        /**
         * User request 2026-11-28 (*"the history units about window opening or closing"*): empty = any; else only the
         * units that did one of these to a window ([org.example.project.scheduler.state.windowChanges]).
         */
        val windowChanges: Set<WindowChange> = emptySet(),
        /** Null = any of the Task relations window's four sections. */
        val relationSection: TaskRelationsDomain.Section? = null,
        /** Yes = bound to another chord than the one it ships with. */
        val shortcutRebound: Tri = Tri.Any,
        /** Null = any: open, minimized or not open. */
        val windowStatus: WindowStatus? = null,
        /** User rule 2026-12-16: null = any device's windows, this one's or the account's other devices' ([WindowEntry.device]). */
        val windowDevice: WindowDevice? = null,
        /** Hidden = one row per window TYPE ([WindowEntry.type]). */
        val windowDuplicates: WindowDuplicates = WindowDuplicates.Shown,
        /**
         * User rule 2026-11-22: empty = any; else only the windows whose search configuration lists one of these types
         * ([WindowEntry.listedKinds]) — several can be checked.
         */
        val windowListedKinds: Set<Kind> = emptySet(),
        /**
         * User rule 2026-11-22: null = any; else only the history units made in this one window, by its frame id
         * (`Search#3`, the id of its [Kind.Window] row) — on this device, since a window is the device's. A window's id is
         * never given to another ([org.example.project.ui.WindowIds]), so this is one window, closed or not.
         */
        val historyMadeInWindow: String? = null,
        /** Yes = the task has at least one box on the calendar ([SchedulerDomain.calendarBoxesOfTask]). */
        val taskOnCalendar: Tri = Tri.Any,
        /**
         * User rule 2026-10-11: **the window of the calendar the task's boxes are asked about**, as two instants (a
         * date and a time — the calendar's "edit…" sets both to the right-click). The task is kept when it has a box
         * touching the window: one still running at [taskBoxesFrom], or starting by [taskBoxesUntil] — with both, one
         * box doing both; with both the same instant, a box the instant is in. Null = no bound on that side.
         * (Until then two DAYS, and "every box of the task lies within them".)
         */
        val taskBoxesFrom: Long? = null,
        val taskBoxesUntil: Long? = null,
        /** Yes = at least one period of this kind is on the calendar. */
        val periodOnCalendar: Tri = Tri.Any,
        /** The same window ([taskBoxesFrom]) for the periods of the kind on the calendar. */
        val periodBoxesFrom: Long? = null,
        val periodBoxesUntil: Long? = null,
        /**
         * **The calendar filter** (user rule 2026-10-01): a GLOBAL filter — about every row, whatever its kind — that
         * keeps only what can be put on the calendar at [calendarAddAtMillis] ([calendarAddable]). Its switch is
         * [calendarAddOn]; the position is kept while it is off, so turning it back on finds it.
         */
        /**
         * User rule 2026-11-04, the search bar's right-click menu: **only what the bar holds with its case**
         * ([matchCase]) **and as whole words** ([wholeWord]) — read the same
         * way ([queryOptions], [matchesWith]); filters, so an element that does not match is no result, and only what
         * matches is highlighted ([matchRanges]). Off by default, and in a configuration stored before them.
         */
        val matchCase: Boolean = false,
        val wholeWord: Boolean = false,
        /** User rule 2026-11-06: the bars hold regular expressions ([TaskTreeSearch.Options.regex]). */
        val regex: Boolean = false,
        /**
         * User rule 2026-11-16, "Where to search": **what of a row the bars are matched against** ([SearchField]); a row
         * answers a bar where one of them does ([fieldsMatch]). Its name alone by default, as before that day.
         */
        val searchIn: Set<SearchField> = DEFAULT_SEARCH_IN,
        /** ...and its children's, those [childDistance] levels below it ([ElementTree.childrenOf]), by [childSearchIn]. */
        val searchChildren: Boolean = false,
        val childSearchIn: Set<SearchField> = DEFAULT_SEARCH_IN,
        val childDistance: Int = 1,
        val calendarAddOn: Boolean = false,
        val calendarAddAtMillis: Long? = null,
        /**
         * User rule 2026-10-07: the calendar filter's stricter state — while it is on ([calendarAddOn]), keep only what
         * can be added there **without removing anything** ([calendarAddKeepsEverything]). The three states of the
         * filter are [CalendarAddFilter]: this and the switch read as one choice.
         */
        val calendarAddKeeping: Boolean = false,
        /**
         * **The "is on the calendar at" filter** (user rule 2026-10-01, the calendar's "edit…"): GLOBAL like the one
         * above — keeps only what is on the timeline at [calendarAtMillis] ([calendarElementsAt]). [calendarAtOn] is
         * its switch; the position is kept while it is off.
         */
        val calendarAtOn: Boolean = false,
        val calendarAtMillis: Long? = null,
        /**
         * Null = every notification the log holds: else only those posted from this instant on — when the app lost
         * the focus, for the notifications window the app opens ([notificationsConfig]).
         */
        val notificationsSinceMillis: Long? = null,
        /**
         * Empty = from anything: else only the notifications that came from one of these ([NotificationSource] — the
         * scheduler engine's "task to do now", a screen break, an alarm…); several can be checked.
         */
        val notificationSources: Set<NotificationSource> = emptySet(),
        /**
         * Empty = every block of the calendar: else only the blocks of these elements, by their Search keys ([keyOf],
         * `Task/…`, `RestrictivePeriod/…`) — what "Blocks on the calendar" opens ([blocksSearchConfig]).
         */
        val blocksOf: Set<String> = emptySet(),
        /**
         * User rule 2026-11-02: the elements kept out of the list, by key: what a Search window opened to find a child
         * starts with, its parent ([ElementTree.childSearchConfig]).
         */
        val excludedElements: Set<String> = emptySet(),
        /**
         * User rule 2026-11-29 (*"filter to only the rows that got added in window [window id]"*): **only the elements added
         * in one window** - its frame id (`Search#3`), or [ADDED_IN_THIS_WINDOW] for the window the list stands in; null =
         * any. What the added elements list opens with ([ADDED_LIST_DEFAULT]); any Search window may ask it.
         */
        val addedIn: String? = null,
        /**
         * User request 2026-11-29: with [addedIn] "any window", **only the windows that are what is checked** - open or not,
         * with a tab in the window bar or none, their added elements shown or hidden ([AddedWindowTrait]). Empty: every one.
         */
        val addedInWindows: Set<AddedWindowTrait> = emptySet(),
        /**
         * User 2026-12-05 (*"the three lists of a search window are supposed to be a single unified code, with simply
         * different contexts associated to them"*): **only the actions on the elements added in one window** - its id, or
         * [ADDED_IN_THIS_WINDOW] for the window the list stands in ([ActionsSource]); null = no window's. What the actions
         * section opens with ([ACTIONS_SECTION_CONTEXT]): its rows are this filter's answer, as the added elements list's
         * are [addedIn]'s, never rows handed to it.
         */
        val actionsOf: String? = null,
        /**
         * User 2026-12-09 (docs/general/window_row.md): **only the items of one left-side menu** ([Kind.MenuItem]) — the page's id
         * (`CustomMenuButtons.PAGES`), or [MENU_OF_THIS_PAGE] for the page the window stands on; null = no menu's. What
         * the left-side menu opens with ([LATERAL_MENU_CONTEXT]): its rows are this filter's answer, read off the menu `App`
         * keeps, as the added elements list's are [addedIn]'s — never rows handed to its window.
         */
        val menuOf: String? = null,
        /**
         * User 2026-12-09 (docs/general/window_row.md: *"The caller defines the search configuration of the window it summons"*): **only
         * the entries the field that opened the window gives** — a drop-down's, a right-click menu's, a list of integers'
         * ([OPTIONS_OF_CALLER]); null = none. What every such list opens with: its rows are this filter's answer, narrowed by
         * the rest of its configuration, never rows drawn beside it.
         */
        val optionsOf: String? = null,
        /**
         * User 2026-12-09 (docs/general/window_row.md: *"The caller defines the search configuration of the window it summons"*): **only
         * the tasks the field that opened the window can take** — a cell's Edit Mode, a parent to add, a "relative to"
         * (no cycle made, the root where it can be one). Null: what its caller says — on where a field picks a task, off
         * elsewhere; false: off, the user's.
         */
        val pickable: Boolean? = null,
        /**
         * User 2026-12-16 (*"filter for only those that are not included in others, which result in a finite list"*): **only the
         * intervals of an element included in no other of the same element** — its stretches — and their bounds ([ElementIntervals]).
         */
        val notIncludedInOthers: Boolean = false,
        /**
         * User rule 2026-11-02: the elements always in the list, by key: **this overrides every other way of narrowing it**,
         * the filters, [excludedElements], the checked kinds and the search text ([results]).
         */
        val includedElements: Set<String> = emptySet(),
        /**
         * User rule 2026-11-12: **only the elements with no parent of these kinds** ([ElementTree.parentsOf]); empty = any.
         * GLOBAL, about every row. With [Kind.Task] in it, the task list also offers the root task ([taskResults]): the one
         * task no task stands above, so *"the root task must be found when the search configurations are only tasks and
         * must not have parents of type [task]"*.
         */
        val noParentOfKinds: Set<Kind> = emptySet(),
        /**
         * User rule 2026-11-12: **only the parents of these elements**, by key ([ElementTree.parentsOf]); empty = any. What
         * the "List of parents" of the actions section searches ([parentsListConfig]).
         */
        val parentsOf: Set<String> = emptySet(),
        /**
         * User request 2026-11-28 (walked: *"the subtasks of Work"*): **only the direct children of these elements**, by key
         * - the rows one of whose parents ([ElementTree.parentIndex]) is one of them; empty = any.
         */
        val childrenOf: Set<String> = emptySet(),
        /**
         * User request 2026-11-28 (walked: *"the alarms changed on a day a timer ran"*): **only the elements a history unit
         * changed** ([org.example.project.scheduler.state.changedElements]) in `[changedFrom, changedUntil]` ([changeTimesOf]);
         * a null bound asks nothing on its side, both null = any.
         */
        val changedFrom: Long? = null,
        val changedUntil: Long? = null,
        /**
         * User rule 2026-11-13, the **parent distance**: how far above the elements of [parentsOf] a parent stands to be
         * listed — 1, the direct parents (the default); 2, their parents alone, not the direct ones (anomaly 2026-11-16)…
         * ([ElementTree.parentsWithin]); [PARENT_DISTANCE_HIGHEST], the highest distance there is. Asks nothing while
         * [parentsOf] is empty.
         */
        val parentDistance: Int = 1,
        /**
         * User rule 2026-11-20 (*"I don't see any sorting search configuration in the down arrow … It means there is a
         * fundamental issue"*): **the tasks the "involvement" order of the presence ratio target evolutions is measured
         * against** ([SortKey.EvolutionInvolvement]), by key. It keeps nothing out: it is what that sort reads, a
         * configuration of the window like any other, shown in its ▾ and changed there.
         */
        val involvementOf: Set<String> = emptySet(),
        /**
         * The Claude Code logs' filters (user rule 2026-10-18), one for the three kinds: only the entries of this project
         * (null = any), and only those written in `[claudeFrom, claudeUntil]` (a null bound asks nothing on its side).
         */
        val claudeProject: String? = null,
        val claudeFrom: Long? = null,
        val claudeUntil: Long? = null,
    ) {
        /** What "Made in" stands on: the scheduler engine, a window, or null for anything. */
        val madeIn: MadeIn?
            get() = when {
                historyEngine == Tri.Yes -> MadeIn.Engine
                else -> historyWindow?.let { MadeIn.Window(it) }
            }

        /** These filters with "Made in" on [choice] — the one field, so the engine and a window are never both asked. */
        fun withMadeIn(choice: MadeIn?): Filters =
            when (choice) {
                null -> copy(historyWindow = null, historyEngine = Tri.Any)
                MadeIn.Engine -> copy(historyWindow = null, historyEngine = Tri.Yes)
                is MadeIn.Window -> copy(historyWindow = choice.window, historyEngine = Tri.Any)
            }

        /** The instant the calendar filter keeps rows for, while it is on and has one; else null. */
        val calendarAddAt: Long?
            get() = calendarAddAtMillis.takeIf { calendarAddOn }

        /** Which of its three states the calendar filter is in ([CalendarAddFilter]). */
        val calendarAddFilter: CalendarAddFilter
            get() = when {
                !calendarAddOn -> CalendarAddFilter.None
                calendarAddKeeping -> CalendarAddFilter.KeepingEverything
                else -> CalendarAddFilter.Addable
            }

        /** These filters with the calendar filter in [state]; its instant is kept whichever it is. */
        fun withCalendarAddFilter(state: CalendarAddFilter): Filters =
            copy(calendarAddOn = state != CalendarAddFilter.None, calendarAddKeeping = state == CalendarAddFilter.KeepingEverything)

        /** The instant the "is on the calendar at" filter keeps rows for, while it is on and has one; else null. */
        val calendarAt: Long?
            get() = calendarAtMillis.takeIf { calendarAtOn }

        /** Whether any filter reads the calendar: the only case its boxes are gathered at all ([results]). */
        val readsCalendar: Boolean
            get() = taskOnCalendar != Tri.Any || taskBoxesFrom != null || taskBoxesUntil != null ||
                periodOnCalendar != Tri.Any || periodBoxesFrom != null || periodBoxesUntil != null

        /** The search bar's filters ([matchCase], [wholeWord], [regex]) as [TaskTreeSearch.ranges] reads them. */
        val queryOptions: TaskTreeSearch.Options get() = TaskTreeSearch.Options(matchCase, wholeWord, regex)

        /** Whether the bars are matched against the rows' names alone, as before "Where to search" ([searchIn]). */
        val searchesNamesOnly: Boolean get() = searchIn == DEFAULT_SEARCH_IN && !searchChildren

        /** Whether "Where to search" checks [field] of a row ([searchIn]), or of its children ([childSearchIn]). */
        fun searches(setting: Setting): Boolean? =
            when (setting) {
                Setting.SearchInId -> SearchField.Id in searchIn
                Setting.SearchInName -> SearchField.Name in searchIn
                Setting.SearchInDescription -> SearchField.Description in searchIn
                Setting.SearchInButtons -> SearchField.Buttons in searchIn
                Setting.SearchInFacts -> SearchField.Facts in searchIn
                Setting.SearchInChildren -> searchChildren
                Setting.ChildSearchInId -> SearchField.Id in childSearchIn
                Setting.ChildSearchInName -> SearchField.Name in childSearchIn
                Setting.ChildSearchInDescription -> SearchField.Description in childSearchIn
                Setting.ChildSearchInButtons -> SearchField.Buttons in childSearchIn
                Setting.ChildSearchInFacts -> SearchField.Facts in childSearchIn
                else -> null
            }

        /** These filters with "Where to search"'s [setting] checked or not. */
        fun withSearches(setting: Setting, on: Boolean): Filters {
            fun Set<SearchField>.with(field: SearchField) = if (on) this + field else this - field
            return when (setting) {
                Setting.SearchInId -> copy(searchIn = searchIn.with(SearchField.Id))
                Setting.SearchInName -> copy(searchIn = searchIn.with(SearchField.Name))
                Setting.SearchInDescription -> copy(searchIn = searchIn.with(SearchField.Description))
                Setting.SearchInButtons -> copy(searchIn = searchIn.with(SearchField.Buttons))
                Setting.SearchInFacts -> copy(searchIn = searchIn.with(SearchField.Facts))
                Setting.SearchInChildren -> copy(searchChildren = on)
                Setting.ChildSearchInId -> copy(childSearchIn = childSearchIn.with(SearchField.Id))
                Setting.ChildSearchInName -> copy(childSearchIn = childSearchIn.with(SearchField.Name))
                Setting.ChildSearchInDescription -> copy(childSearchIn = childSearchIn.with(SearchField.Description))
                Setting.ChildSearchInButtons -> copy(childSearchIn = childSearchIn.with(SearchField.Buttons))
                Setting.ChildSearchInFacts -> copy(childSearchIn = childSearchIn.with(SearchField.Facts))
                else -> this
            }
        }

        /**
         * Anomaly 2026-11-15 (*"Root of a tree to yes, and the search result list of the original window shows elements
         * that are not task. Fix those kinds of errors all around the app"*): **a filter of one type, on, keeps the
         * elements of that type alone** — the types of every such filter that is on, or null where none is ([isOn],
         * [Setting.section]). Until that day another type's elements passed it untouched. A "creation" row stays
         * where it creates one of those types (user 2026-11-28), and goes with the others. Not while the calendar's instant is a filter ([calendarAt], [calendarAddAt]): that one
         * answers for every type, and the calendar's "edit…" sets the task's and the period's box bounds beside it
         * ([calendarAtConfig]) while the alarms, timers and reminders there stay listed.
         */
        val onlyKinds: Set<Kind>?
            get() = if (calendarAt != null || calendarAddAt != null) null else Setting.entries
                .filter { setting -> setting.section != null && roleOf(setting) == SettingRole.Filter && isOn(setting) }
                .mapNotNullTo(HashSet()) { it.section }
                .takeIf { it.isNotEmpty() }

        /** How many filters are set to something other than "any" — the Search window's button shows it. */
        val activeCount: Int
            // A filter of the three Claude kinds is one filter, listed once per kind.
            get() = Setting.entries.count { isOn(it) && it !in CLAUDE_SETTING_ECHOES }

        /**
         * Whether [setting] is a filter set to something other than "any" — the one statement of it, read by the
         * count above and by the Configuration Search window's "filters that are on". A setting that is not a
         * filter (the search text, the types, a Sort by) is never on.
         */
        /**
         * User rule 2026-11-27: **what [setting] holds here** — the field(s) [isOn] reads, so two contexts where it is on
         * with different values are told apart ([settingValue]). Null: none here.
         */
        fun valueOf(setting: Setting): Any? =
            when (setting) {
                Setting.CalendarAdd -> calendarAddAt
                Setting.CalendarAt -> calendarAt
                Setting.TaskInTree -> taskInTree
                Setting.TaskTreeRoot -> taskTreeRoot
                Setting.TaskSchedulable -> taskSchedulable
                Setting.TaskCategory -> taskCategory
                Setting.HasCategory -> hasCategory
                Setting.AddedIn -> addedIn to addedInWindows
                Setting.ActionsOf -> actionsOf
                Setting.MenuOf -> menuOf
                Setting.OptionsOf -> optionsOf
                Setting.Pickable -> pickable
                Setting.NotIncludedInOthers -> notIncludedInOthers
                Setting.CategoryHasRules -> categoryHasRules
                Setting.PeriodOriginSetting -> periodOrigin
                Setting.PeriodDrawingSetting -> periodDrawing
                Setting.PeriodResilienceSetting -> periodResilience to periodResilienceTask
                Setting.AlarmStateSetting -> alarmState
                Setting.AlarmDays -> alarmDays
                Setting.DatedOnDays -> datedOnDays
                Setting.DatedFrom -> datedFrom
                Setting.DatedUntil -> datedUntil
                Setting.CheckedOnDays -> checkedOnDays
                Setting.LettersAt -> lettersIn to letters
                Setting.RowsListed -> Triple(rowsListedOf, rowsListedFrom, rowsListedUntil)
                Setting.ArrowCategory -> arrowCategories
                Setting.TimerStateSetting -> timerState
                Setting.ChronoStateSetting -> chronoState
                Setting.QuotaRepeatsSetting -> quotaRepeats
                Setting.ReminderRepeatsSetting -> reminderRepeats
                Setting.HistoryCategorySetting -> historyCategory
                Setting.HistoryWindowSetting -> madeIn
                Setting.HistoryUndoneSetting -> historyUndone
                Setting.HistoryChangedKindsSetting -> historyChangedKinds
                Setting.HistoryChangedElementSetting -> historyChangedElement
                Setting.HistoryWindowChangeSetting -> windowChanges
                Setting.RelationSectionSetting -> relationSection
                Setting.ShortcutReboundSetting -> shortcutRebound
                Setting.WindowStatusSetting -> windowStatus
                Setting.WindowDeviceSetting -> windowDevice
                Setting.WindowDuplicatesSetting -> windowDuplicates
                Setting.WindowListedKindsSetting -> windowListedKinds
                Setting.HistoryMadeInWindowSetting -> historyMadeInWindow
                Setting.TaskOnCalendar -> taskOnCalendar
                Setting.TaskBoxesFrom -> taskBoxesFrom
                Setting.TaskBoxesUntil -> taskBoxesUntil
                Setting.PeriodOnCalendar -> periodOnCalendar
                Setting.PeriodBoxesFrom -> periodBoxesFrom
                Setting.PeriodBoxesUntil -> periodBoxesUntil
                Setting.BlockElements -> blocksOf
                Setting.ExcludedElements -> excludedElements
                Setting.IncludedElements -> includedElements
                Setting.NoParentOfKinds -> noParentOfKinds
                Setting.ParentsOf -> parentsOf
                Setting.ChildrenOf -> childrenOf
                Setting.ChangedFrom -> changedFrom
                Setting.ChangedUntil -> changedUntil
                Setting.InvolvementOf -> involvementOf
                Setting.ParentDistance -> parentDistance
                Setting.NotificationSourceSetting -> notificationSources
                Setting.PromptProject, Setting.AnswerProject, Setting.ReasoningProject -> claudeProject
                Setting.PromptFrom, Setting.AnswerFrom, Setting.ReasoningFrom -> claudeFrom
                Setting.PromptUntil, Setting.AnswerUntil, Setting.ReasoningUntil -> claudeUntil
                else -> null
            }

        fun isOn(setting: Setting): Boolean =
            when (setting) {
                Setting.MatchCase -> matchCase
                Setting.WholeWord -> wholeWord
                Setting.Regex -> regex
                Setting.CalendarAdd -> calendarAddAt != null
                Setting.CalendarAt -> calendarAt != null
                Setting.TaskInTree -> taskInTree != Tri.Any
                Setting.TaskTreeRoot -> taskTreeRoot != Tri.Any
                Setting.TaskSchedulable -> taskSchedulable != Tri.Any
                Setting.TaskCategory -> taskCategory != null
                Setting.HasCategory -> hasCategory != Tri.Any
                Setting.AddedIn -> addedIn != null
                Setting.ActionsOf -> actionsOf != null
                Setting.MenuOf -> menuOf != null
                Setting.OptionsOf -> optionsOf != null
                Setting.Pickable -> pickable == true
                Setting.NotIncludedInOthers -> notIncludedInOthers
                Setting.CategoryHasRules -> categoryHasRules != Tri.Any
                Setting.PeriodOriginSetting -> periodOrigin != PeriodOrigin.Any
                Setting.PeriodDrawingSetting -> periodDrawing != null
                Setting.PeriodResilienceSetting -> periodResilience != ResilienceLevel.Any && periodResilienceTask != null
                Setting.AlarmStateSetting -> alarmState != AlarmState.Any
                Setting.AlarmDays -> alarmDays.isNotEmpty()
                Setting.DatedOnDays -> datedOnDays.isNotEmpty()
                Setting.DatedFrom -> datedFrom != null
                Setting.DatedUntil -> datedUntil != null
                Setting.CheckedOnDays -> checkedOnDays.isNotEmpty()
                Setting.LettersAt -> letters.isNotEmpty()
                Setting.RowsListed -> rowsListedFrom != null || rowsListedUntil != null
                Setting.ArrowCategory -> arrowCategories.isNotEmpty()
                Setting.TimerStateSetting -> timerState != TimerState.Any
                Setting.ChronoStateSetting -> chronoState != TimerState.Any
                Setting.QuotaRepeatsSetting -> quotaRepeats != Tri.Any
                Setting.ReminderRepeatsSetting -> reminderRepeats != ReminderRepeats.Any
                Setting.HistoryCategorySetting -> historyCategory != null
                Setting.HistoryWindowSetting -> madeIn != null
                Setting.HistoryUndoneSetting -> historyUndone != Tri.Any
                Setting.HistoryChangedKindsSetting -> historyChangedKinds.isNotEmpty()
                Setting.HistoryChangedElementSetting -> historyChangedElement != null
                Setting.HistoryWindowChangeSetting -> windowChanges.isNotEmpty()
                Setting.RelationSectionSetting -> relationSection != null
                Setting.ShortcutReboundSetting -> shortcutRebound != Tri.Any
                Setting.WindowStatusSetting -> windowStatus != null
                Setting.WindowDeviceSetting -> windowDevice != null
                Setting.WindowDuplicatesSetting -> windowDuplicates != WindowDuplicates.Shown
                Setting.WindowListedKindsSetting -> windowListedKinds.isNotEmpty()
                Setting.HistoryMadeInWindowSetting -> historyMadeInWindow != null
                Setting.TaskOnCalendar -> taskOnCalendar != Tri.Any
                Setting.TaskBoxesFrom -> taskBoxesFrom != null
                Setting.TaskBoxesUntil -> taskBoxesUntil != null
                Setting.PeriodOnCalendar -> periodOnCalendar != Tri.Any
                Setting.PeriodBoxesFrom -> periodBoxesFrom != null
                Setting.PeriodBoxesUntil -> periodBoxesUntil != null
                Setting.BlockElements -> blocksOf.isNotEmpty()
                Setting.ExcludedElements -> excludedElements.isNotEmpty()
                Setting.IncludedElements -> includedElements.isNotEmpty()
                Setting.NoParentOfKinds -> noParentOfKinds.isNotEmpty()
                Setting.ParentsOf -> parentsOf.isNotEmpty()
                Setting.ChildrenOf -> childrenOf.isNotEmpty()
                Setting.ChangedFrom -> changedFrom != null
                Setting.ChangedUntil -> changedUntil != null
                Setting.InvolvementOf -> involvementOf.isNotEmpty()
                Setting.ParentDistance -> parentsOf.isNotEmpty() && parentDistance != 1
                Setting.NotificationSourceSetting -> notificationSources.narrows(org.example.project.scheduler.state.NotificationSource.entries)
                Setting.PromptProject, Setting.AnswerProject, Setting.ReasoningProject -> claudeProject != null
                Setting.PromptFrom, Setting.AnswerFrom, Setting.ReasoningFrom -> claudeFrom != null
                Setting.PromptUntil, Setting.AnswerUntil, Setting.ReasoningUntil -> claudeUntil != null
                else -> false
            }

        /**
         * User 2026-11-27 (*"A search configuration element that matches with everything shouldn't be put in 'Currently on'
         * or 'Default for this'"*): **a check-box filter whose boxes cover every row narrows while some are checked and not
         * all** — every box checked is none set, as for the types (user rule 2026-11-26). Only where every row answers one
         * box (a notification's source: [NotificationSource.of] has "other"): "Rings on", "Dated on", "Changed element
         * types" and "Lists types" checked whole still keep out a row with no day, date, change or type (user rule
         * 2026-11-27, `SearchWindowTest.dated_on_keeps_the_rows_dated_on_a_checked_weekday`). [results] asks them through
         * [isOn] alone.
         */
        private fun Set<*>.narrows(every: Collection<*>): Boolean = isNotEmpty() && !containsAll(every)

        /**
         * User 2026-12-09: **these filters with [setting] back to "any"** — the fields [isOn] reads for it, at their
         * defaults: what a row a filter does not start at is asked of ([filtersOnly], [Config.filtersFrom]).
         */
        fun without(setting: Setting): Filters {
            val d = Filters()
            return when (setting) {
                Setting.MatchCase -> copy(matchCase = false)
                Setting.WholeWord -> copy(wholeWord = false)
                Setting.Regex -> copy(regex = false)
                Setting.CalendarAdd -> copy(calendarAddOn = false, calendarAddKeeping = false)
                Setting.CalendarAt -> copy(calendarAtOn = false)
                Setting.TaskInTree -> copy(taskInTree = d.taskInTree)
                Setting.TaskTreeRoot -> copy(taskTreeRoot = d.taskTreeRoot)
                Setting.TaskSchedulable -> copy(taskSchedulable = d.taskSchedulable)
                Setting.TaskCategory -> copy(taskCategory = null)
                Setting.HasCategory -> copy(hasCategory = d.hasCategory)
                Setting.AddedIn -> copy(addedIn = null, addedInWindows = emptySet())
                Setting.ActionsOf -> copy(actionsOf = null)
                Setting.MenuOf -> copy(menuOf = null)
                Setting.OptionsOf -> copy(optionsOf = null)
                Setting.Pickable -> copy(pickable = false)
                Setting.NotIncludedInOthers -> copy(notIncludedInOthers = false)
                Setting.CategoryHasRules -> copy(categoryHasRules = d.categoryHasRules)
                Setting.PeriodOriginSetting -> copy(periodOrigin = d.periodOrigin)
                Setting.PeriodDrawingSetting -> copy(periodDrawing = null)
                Setting.PeriodResilienceSetting -> copy(periodResilience = d.periodResilience, periodResilienceTask = null)
                Setting.AlarmStateSetting -> copy(alarmState = d.alarmState)
                Setting.AlarmDays -> copy(alarmDays = emptySet())
                Setting.DatedOnDays -> copy(datedOnDays = emptySet())
                Setting.DatedFrom -> copy(datedFrom = null)
                Setting.DatedUntil -> copy(datedUntil = null)
                Setting.CheckedOnDays -> copy(checkedOnDays = emptySet())
                Setting.LettersAt -> copy(letters = emptyMap())
                Setting.RowsListed -> copy(rowsListedFrom = null, rowsListedUntil = null)
                Setting.ArrowCategory -> copy(arrowCategories = emptySet())
                Setting.TimerStateSetting -> copy(timerState = d.timerState)
                Setting.ChronoStateSetting -> copy(chronoState = d.chronoState)
                Setting.QuotaRepeatsSetting -> copy(quotaRepeats = d.quotaRepeats)
                Setting.ReminderRepeatsSetting -> copy(reminderRepeats = d.reminderRepeats)
                Setting.HistoryCategorySetting -> copy(historyCategory = null)
                Setting.HistoryWindowSetting -> copy(historyWindow = null, historyEngine = d.historyEngine)
                Setting.HistoryUndoneSetting -> copy(historyUndone = d.historyUndone)
                Setting.HistoryChangedKindsSetting -> copy(historyChangedKinds = emptySet())
                Setting.HistoryChangedElementSetting -> copy(historyChangedElement = null)
                Setting.HistoryWindowChangeSetting -> copy(windowChanges = emptySet())
                Setting.RelationSectionSetting -> copy(relationSection = null)
                Setting.ShortcutReboundSetting -> copy(shortcutRebound = d.shortcutRebound)
                Setting.WindowStatusSetting -> copy(windowStatus = null)
                Setting.WindowDeviceSetting -> copy(windowDevice = null)
                Setting.WindowDuplicatesSetting -> copy(windowDuplicates = d.windowDuplicates)
                Setting.WindowListedKindsSetting -> copy(windowListedKinds = emptySet())
                Setting.HistoryMadeInWindowSetting -> copy(historyMadeInWindow = null)
                Setting.TaskOnCalendar -> copy(taskOnCalendar = d.taskOnCalendar)
                Setting.TaskBoxesFrom -> copy(taskBoxesFrom = null)
                Setting.TaskBoxesUntil -> copy(taskBoxesUntil = null)
                Setting.PeriodOnCalendar -> copy(periodOnCalendar = d.periodOnCalendar)
                Setting.PeriodBoxesFrom -> copy(periodBoxesFrom = null)
                Setting.PeriodBoxesUntil -> copy(periodBoxesUntil = null)
                Setting.BlockElements -> copy(blocksOf = emptySet())
                Setting.ExcludedElements -> copy(excludedElements = emptySet())
                Setting.IncludedElements -> copy(includedElements = emptySet())
                Setting.NoParentOfKinds -> copy(noParentOfKinds = emptySet())
                Setting.ParentsOf -> copy(parentsOf = emptySet(), parentDistance = d.parentDistance)
                Setting.ChildrenOf -> copy(childrenOf = emptySet())
                Setting.ChangedFrom -> copy(changedFrom = null)
                Setting.ChangedUntil -> copy(changedUntil = null)
                Setting.InvolvementOf -> copy(involvementOf = emptySet())
                Setting.ParentDistance -> copy(parentDistance = d.parentDistance)
                Setting.NotificationSourceSetting -> copy(notificationSources = emptySet())
                Setting.PromptProject, Setting.AnswerProject, Setting.ReasoningProject -> copy(claudeProject = null)
                Setting.PromptFrom, Setting.AnswerFrom, Setting.ReasoningFrom -> copy(claudeFrom = null)
                Setting.PromptUntil, Setting.AnswerUntil, Setting.ReasoningUntil -> copy(claudeUntil = null)
                else -> this
            }
        }
    }

    /**
     * What a list can be ordered by. [kind] null = a key every list has; else the key belongs to that kind's
     * rows only. Which keys a list offers is [sortKeysOf]'s answer.
     */
    enum class SortKey(val kind: Kind?, val label: String) {
        /** The same name, then names starting with the query, then the rest — the order before sorts existed. */
        Relevance(null, "relevance"),
        Name(null, "name"),
        /** The drop-down's order of the kinds — the whole list only. */
        Type(null, "type"),
        /**
         * The order the calendar's hover bubble names what is under the cursor in ([CalendarBubbleRank]) — the
         * whole list only, and what the calendar's "edit…" opens sorted by ([calendarAtConfig]).
         */
        CalendarBubble(null, "calendar bubble order"),
        /** The creation rows above every other row (user rule 2026-10-30) — a one-kind search's default ([defaultSortsOf]). */
        CreationFirst(null, "creation elements first"),
        TaskPriority(Kind.Task, "priority"),
        TaskPathLength(Kind.Task, "path length"),
        TaskPathCount(Kind.Task, "number of paths"),
        TaskInTree(Kind.Task, "in a task tree"),
        CategoryTasks(Kind.Category, "tasks"),
        CategoryRules(Kind.Category, "rules"),
        PeriodsPlaced(Kind.RestrictivePeriod, "periods placed"),
        AlarmTime(Kind.Alarm, "time"),
        TimerDuration(Kind.Timer, "duration"),
        ReminderTime(Kind.Reminder, "time"),
        ReminderCadence(Kind.Reminder, "cadence"),
        /** When the block starts on the calendar ([CalendarBlock.startMillis]). */
        BlockStart(Kind.CalendarBlock, "start"),
        HistoryDate(Kind.HistoryUnit, "date"),
        NotificationDate(Kind.Notification, "date"),
        RelationSection(Kind.TaskRelation, "section"),
        ShortcutChord(Kind.Shortcut, "chord"),
        /**
         * User rule 2026-11-20: **the evolutions given to the tasks of [Filters.involvementOf] first, then those relative to
         * one of them, then the rest** ([PresenceEvolutions.involvementGroups]) — what the "Presence ratio target
         * evolutions" field's window opens sorted by, a sort like any other.
         */
        EvolutionInvolvement(Kind.PresenceEvolution, "involvement of the tasks of \"Involvement of\""),
        /** The same for the minimum length target evolutions: those given to the tasks of [Filters.involvementOf] first. */
        MinimumInvolvement(Kind.MinimumEvolution, "involvement of the tasks of \"Involvement of\""),
        /** [WindowStatus]'s order: open, minimized, not open. */
        WindowState(Kind.Window, "state"),
        /** User rule 2026-11-22: by id — the window's type, then its number ([windowIdOrder]). */
        WindowId(Kind.Window, "id"),
        /**
         * When a Claude Code log entry was written ([ClaudeLogCatalog.timeOf], read off its id) — common to a prompt, an
         * answer and a reasoning chain, so one key about every row (user rule 2026-10-30). The rows of the other kinds have
         * no value for it. The builds before had one per kind (`PromptDate`, `AnswerDate`, `ReasoningDate`), read as this.
         */
        Date(null, "date"),
        /**
         * User rule 2026-11-16 (*"I want the same logic everywhere, what changes are the default values in search
         * configurations in some contexts"*): **the order the rows have in the tree they come from** — a given list's own
         * order ([results]' `given`), the configurations tree's for the search configurations ([ConfigurationRows]). What
         * the ▾'s own search sorts by ([CONFIGURATION_SEARCH]); a row from no tree has no value, and goes last.
         */
        TreeOrder(null, "tree order"),
        /**
         * User request 2026-11-27 (*"sort them by the last character of their id"*): **the id read from its last character
         * back** - its last character decides, the one before it a tie, and so on.
         */
        IdFromEnd(null, "id, from its last character"),
        /**
         * User rule 2026-11-29 (*"sort on the date the user added it in window [window id]"*): **the order the rows were
         * added in the window "Added in window" names** ([Filters.addedIn]), the first added first - that window's added
         * elements keep that order. A row not added there has no value, and goes last.
         */
        AddedOrder(null, "when added to the window"),
        /**
         * User request 2026-11-29 (walked: *"sorted by the time the user gave them this category"*): **when the row was given
         * the categories it carries**, the latest of them, read off the history ([categoryGivenAt]). A row given none
         * since the history began has no value, and goes last.
         */
        CategoryGiven(null, "when given its category"),

        /** `docs/general/window_row.md` § *Elements*: any element's priority ([ElementPriorities]), a task's its own. */
        Priority(null, "priority"),

        /**
         * User request 2026-11-29 (walked: *"a row named hello! appearing as the second row … 'yo' as the 9th row"*): **the
         * order the rows were dragged into** ([Config.arranged]) — those dragged first, in that order, the others after. A
         * drop under "Arrange by dragging" puts it first in the sorts, so the order stays once dragging is turned off and the
         * rows' presses work again (it was read only while dragging was on).
         */
        Arranged(null, "the order dragged into"),
    }

    /**
     * The keys offered for the whole list ([kind] null: relevance, name, type, the calendar bubble's order, the log
     * entries' date) or for one kind's rows (relevance, name, and that kind's own keys).
     */
    fun sortKeysOf(kind: Kind?): List<SortKey> =
        if (kind == null) {
            listOf(SortKey.Relevance, SortKey.Name, SortKey.Type, SortKey.CalendarBubble, SortKey.CreationFirst, SortKey.Date, SortKey.TreeOrder, SortKey.IdFromEnd, SortKey.AddedOrder, SortKey.CategoryGiven, SortKey.Priority, SortKey.Arranged)
        } else {
            listOf(SortKey.Relevance, SortKey.Name) + SortKey.entries.filter { it.kind == kind }
        }

    /**
     * User request 2026-11-28 (walked: *"the alarms by their time"*, looked for under ▾ › Order): **the methods a "Sort by"
     * offers** — one type's own ([kind]: relevance, name, its keys); the whole list's (null) its own keys, then every
     * type's ("alarm: time"), which order that type's rows among the places they hold ([SortMethod]). The same list the
     * type's own "Sort by" writes, so a method checked in one is checked in the other.
     */
    fun sortMethodsOffered(kind: Kind?): List<SortMethod> =
        sortKeysOf(kind).map { SortMethod(kind, it) } +
            (if (kind == null) SortKey.entries.filter { it.kind != null }.map { SortMethod(it.kind, it) } else emptyList())

    /**
     * One sorting method of the list at the top of the Configuration Search window: a [key], the rows it is
     * about ([kind] null = every row; else that kind's rows only), and its direction. A method is identified
     * by its kind and key ([sameMethod]) — the list holds each at most once, whatever its direction.
     *
     * The list is ordered **dominant first**, and applied as stable sorts from the least dominant up, so a
     * method only decides between rows every method above it leaves tied. A method about one kind orders that
     * kind's rows **among the places they already hold** ([results]): it never moves a row of another kind,
     * which is what lets "alarm: time" sit anywhere in the list without pulling the alarms to one end.
     */
    data class SortMethod(val kind: Kind?, val key: SortKey, val descending: Boolean = false) {
        fun sameMethod(other: SortMethod): Boolean = kind == other.kind && key == other.key

        val label: String get() = (kind?.label?.let { "$it: " } ?: "") + key.label
    }

    /** Relevance over the whole list — the order the window had before it could be sorted. */
    val DEFAULT_SORTS: List<SortMethod> = listOf(SortMethod(null, SortKey.Relevance))

    /** The tree's order, then relevance — what a search of the search configurations sorts by ([defaultSortsOf]). */
    val TREE_ORDER_SORTS: List<SortMethod> = listOf(SortMethod(null, SortKey.TreeOrder), SortMethod(null, SortKey.Relevance))

    /** The creation rows first, then relevance — what a one-kind search sorts by unless the user says otherwise. */
    val CREATION_FIRST_SORTS: List<SortMethod> = listOf(SortMethod(null, SortKey.CreationFirst), SortMethod(null, SortKey.Relevance))

    /**
     * User rule 2026-10-30: **the default sorting of a search configuration**, read off the configuration alone — never
     * off its sorting — or null where it has none (the Sort by's "Default" button is then grey). The one default: ONE
     * kind checked that the user can make ([CREATABLE]) and nothing else — no text, no filter on — sorts its creation row
     * ([withCreatedKindRows]) to the top. What is added, the actions' bars and the rest of the window's own state are not
     * the search, and say nothing here. The logs' kinds and nothing else — the logs page's button's configuration,
     * [claudeLogsConfig], or some of its kinds — sort by their date, newest first ([CLAUDE_SORTS]), on any page.
     */
    fun defaultSortsOf(config: Config): List<SortMethod>? {
        // User rule 2026-11-16: the search configurations alone are in the tree's order, whatever the bar holds — the ▾'s.
        if (config.searchedKinds == setOf(Kind.SearchConfiguration)) return TREE_ORDER_SORTS
        // User rule 2026-11-29: a window's added elements are in the order they were added, whatever else narrows them.
        if (config.filters.addedIn != null && config.query.isBlank()) return ADDED_ORDER_SORTS
        // User rule 2026-11-25 (*"the creation element must appear at the top … fix it as well for other contexts"*): the
        // element a pop-up comes from, excluded from its own list, is no filter of the user's.
        if (config.query.isNotBlank() || config.filters.copy(excludedElements = emptySet()).activeCount > 0) return null
        if (config.searchedKinds.isNotEmpty() && config.searchedKinds.all { it in CLAUDE_KINDS }) return CLAUDE_SORTS
        val kind = config.searchedKinds.singleOrNull() ?: return null
        return CREATION_FIRST_SORTS.takeIf { kind in CREATABLE }
    }

    /**
     * User rule 2026-10-30: [after] — the edit of a Search window's configuration [before] — with the default sorting
     * followed. A change of the sorting is the user's, and stops the following; while it follows ([Config.sortFollowsDefault],
     * from the window's opening or the last click on "Default"), a new search configuration takes its default
     * ([defaultSortsOf]) — one with none keeps the sorting it has. Every edit of a configuration goes through it
     * (`App.setSearchConfig`), but an undo, which puts a configuration back as it was.
     */
    fun withDefaultSortFollowed(before: Config, after: Config): Config {
        if (after.sorts != before.sorts && after.sortFollowsDefault == before.sortFollowsDefault) {
            return after.copy(sortFollowsDefault = false)
        }
        if (!after.sortFollowsDefault) return after
        val sameSearch = after.query == before.query && after.kinds == before.kinds && after.filters == before.filters
        if (sameSearch && after.sortFollowsDefault == before.sortFollowsDefault) return after
        return withDefaultSort(after)
    }

    /**
     * User rule 2026-11-04: **a Search window's "configurations" are its search configurations** — what a button of the
     * lateral menu (or any opener) compares to bring back the window that has them, else open a new one, and what its
     * "Update" compares. The search as the window holds it once opened ([withDefaultSort]: a window of tasks alone sorts
     * them newest first), and none of the window's own state: the added elements, the actions' bars and picks, where an
     * action places, the window it was opened from or the element it comes from.
     *
     * Anomaly 2026-11-04: compared whole and as written, the Task Scheduler page's Search button never found the window it
     * had opened — that window had taken its default sorting — and opened a new one at every press.
     */
    fun searchConfigurations(config: Config): Config =
        withDefaultSort(config).copy(
            sortFollowsDefault = false,
            added = emptyList(),
            addedFor = null,
            actionQuery = "",
            toggledActionRows = emptySet(),
            pinnedActionRow = null,
            pinOpenedRows = emptySet(),
            actionSearch = "",
            pickedBlocks = emptySet(),
            pickedTimers = emptySet(),
            compactTimers = false,
            pickedChronos = emptySet(),
            compactChronos = false,
            resiliencePeriod = null,
            calendarClickMillis = null,
            placement = Placement(),
            openedFrom = null,
            settingsChangedAt = emptyMap(),
            elementSource = null,
            inside = emptyMap(),
        )

    /**
     * User rule 2026-11-13 (*"Every typing must create a history unit"*): the window drawn inside another whose BAR was
     * typed in between [before] and [after] ([Config.inside]) — the one entry that changed, by its search text alone —
     * by its id; null for any other change. A run of keystrokes there is one History Unit, as in a Search window's own bar.
     */
    fun insideTypedIn(before: Map<String, String>, after: Map<String, String>): String? {
        val key = (before.keys + after.keys).singleOrNull { before[it] != after[it] } ?: return null
        val was = Config.decode(before[key])
        val now = Config.decode(after[key])
        return when {
            was != null && now != null -> key.takeIf { was.copy(query = now.query) == now }
            // It gained or lost its entry by its text alone: what it opens with has none.
            else -> key.takeIf { (was ?: now)?.query?.isNotEmpty() == true && (was ?: now)?.copy(query = "")?.let { it.inside.isEmpty() } == true }
        }
    }

    /** The part of its window's id the actions section's own ends with (`embeddedSearchId`). */
    const val ACTIONS_SECTION_PART: String = "actions"

    /**
     * Anomaly 2026-11-21 (*"I type something in the search bar of the action section, close the window, re-open it …
     * the top arrow doesn't give me the previous text"*): **the actions section's bar is a Search bar like any other**,
     * whose text is its window's [Config.actionSearch] — the window [relative] (`""`: the stored window itself) of the
     * bar whose id below the stored window's is this one; null for any other bar.
     */
    fun actionsBarOf(relative: String): String? =
        relative.takeIf { it.endsWith("/$ACTIONS_SECTION_PART") }?.removeSuffix("/$ACTIONS_SECTION_PART")

    /**
     * The window drawn inside another whose ACTIONS SECTION's bar was typed in between [before] and [after]
     * ([Config.inside], [actionsBarOf]) — the one entry that changed, by its [Config.actionSearch] alone; null for any other
     * change. An entry gained or lost held only that text (what it opens with has none).
     */
    fun insideActionsTypedIn(before: Map<String, String>, after: Map<String, String>): String? {
        val key = (before.keys + after.keys).singleOrNull { before[it] != after[it] } ?: return null
        val was = Config.decode(before[key])
        val now = Config.decode(after[key])
        val from = was ?: now?.copy(actionSearch = "") ?: return null
        val to = now ?: was?.copy(actionSearch = "") ?: return null
        return key.takeIf { from.actionSearch != to.actionSearch && from.copy(actionSearch = to.actionSearch) == to }
    }

    /** Whether two Search windows' configurations, as stored, have the same [searchConfigurations]. */
    fun sameSearchConfigurations(a: String?, b: String?): Boolean =
        searchConfigurations(Config.decode(a) ?: Config()) == searchConfigurations(Config.decode(b) ?: Config())

    /**
     * User rule 2026-11-05: **a Search window's whole state**, as a menu button keeps it — its search as the window holds
     * it once opened (its default sorting taken), its added elements told apart by their ids alone (not their order), its
     * actions' bars, picks and fields. Not the window it was opened from, nor when its settings were last changed.
     */
    fun searchWindowState(config: Config): Config =
        withDefaultSort(config).copy(
            sortFollowsDefault = false,
            added = config.added.distinct().sorted(),
            openedFrom = null,
            settingsChangedAt = emptyMap(),
        )

    /** Whether two Search windows' configurations, as stored, have the same [searchWindowState]. */
    fun sameSearchWindowState(a: String?, b: String?): Boolean =
        searchWindowState(Config.decode(a) ?: Config()) == searchWindowState(Config.decode(b) ?: Config())

    /** [config] with its default sorting ([defaultSortsOf]) while it follows it; as it is otherwise. A window opened is read through it. */
    fun withDefaultSort(config: Config): Config {
        if (!config.sortFollowsDefault) return config
        val sorts = defaultSortsOf(config) ?: return config
        return if (sorts == config.sorts) config else config.copy(sorts = sorts)
    }

    /** What the Sort by's "Default" button sets: the default sorting, followed from now on. Null where there is none. */
    fun defaultSortApplied(config: Config): Config? =
        defaultSortsOf(config)?.let { config.copy(sorts = it, sortFollowsDefault = true) }

    /** [sorts] with [method] at the bottom (checked in a drop-down), or without it (unchecked, or its ✕). */
    fun withSortMethod(sorts: List<SortMethod>, method: SortMethod, on: Boolean): List<SortMethod> {
        val rest = sorts.filterNot { it.sameMethod(method) }
        return if (on) rest + method else rest
    }

    /**
     * User rule 2026-11-22: **one part of a task row** ([Config.rowLayout]) — what the row can show, each drawn by the
     * tree cell's own code ([org.example.project.scheduler.ui.TaskRow]), only the order and the choice being the window's.
     */
    enum class RowPart(val label: String, val tasksOnly: Boolean = false) {
        Kind("type"),
        Arrow("expansion arrow"),
        RelativePriority("priority relative to the parent", tasksOnly = true),
        Title("title, uncut"),
        Path("path", tasksOnly = true),
        Priority("priority percentage", tasksOnly = true),
        MinimumTime("minimum time", tasksOnly = true),
        Categories("categories"),
        NotInTree("not-in-a-tree logo", tasksOnly = true),
        /** User 2026-11-29: what a row of any type says after its name (an alarm's time, a timer's state…). */
        Detail("details"),
        Id("id"),
        /** When it was given the categories it carries ([categoryGivenOrder], [categoryGivenLabel]). */
        CategoryGiven("when given its category"),
        /** The windows whose added elements hold it ([addedHolders]). */
        AddedIn("in the added elements of"),
        /**
         * User 2026-12-01 (*"a window showing two rows … 'Claude: [percentage]'"*): a quota's target progression now, redrawn
         * at the pace it moves (`QuotaPercentText`); after the title, the title reads "Claude:".
         */
        Progression("target progression (quota rows)"),
        Inputs("task inputs", tasksOnly = true),
        ;

        companion object {
            /** A stored layout: the parts this build knows, each once, in their order. */
            fun decode(names: List<String>): List<RowPart> =
                names.mapNotNull { name -> entries.firstOrNull { it.name == name } }.distinct()

            /** The user's example (2026-11-22): the arrow, then the share of the parent, then the whole title. */
            val ARROW_RELATIVE_TITLE: List<RowPart> = listOf(Arrow, RelativePriority, Title)
        }
    }

    /** [layout] with [part] added at its end ([on]) or taken out of it. */
    fun withRowPart(layout: List<RowPart>, part: RowPart, on: Boolean): List<RowPart> =
        if (on) (if (part in layout) layout else layout + part) else layout - part

    /** [layout] with the part at [from] moved to [to] — the others keep their order around it. */
    fun movedRowPart(layout: List<RowPart>, from: Int, to: Int): List<RowPart> {
        if (from !in layout.indices) return layout
        val list = layout.toMutableList()
        val part = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), part)
        return list
    }

    /** [sorts] with the method at [from] dragged to [to] — the others keep their order around it. */
    fun movedSortMethod(sorts: List<SortMethod>, from: Int, to: Int): List<SortMethod> {
        if (from !in sorts.indices) return sorts
        val list = sorts.toMutableList()
        val method = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), method)
        return list
    }

    /**
     * Every configuration of the Search window, which the Configuration Search window lists — one section per
     * kind, after the [section]-less ones that are about the search as a whole (the two the Search window
     * itself shows, and the sorting methods about every row). The window finds them by [label]
     * ([configurations]). A [sorts] setting is a drop-down with a check box per sorting method of its section's
     * rows ([sortKeysOf]); checking one adds it at the bottom of the [Config.sorts] list.
     */
    enum class Setting(val section: Kind?, val label: String, val sorts: Boolean = false) {
        SearchText(null, "Search text"),
        /** User rule 2026-11-04: filters on what the bar holds ([Filters.matchCase], [Filters.wholeWord]). */
        MatchCase(null, "Match case"),
        WholeWord(null, "Match whole word"),
        /** User rule 2026-11-06: the bars hold regular expressions ([Filters.regex]). */
        Regex(null, "Use regular expression"),
        /**
         * User rule 2026-11-16, "Search › Where to search": **what of a row the bars are matched against** — its id, its
         * name (the only one, by default), its description, its buttons ([Filters.searchIn], [SearchField]) — and its
         * children's, at a distance ([Filters.searchChildren], [Filters.childSearchIn], [Filters.childDistance]).
         */
        SearchInId(null, "Search in ids"),
        SearchInName(null, "Search in names"),
        SearchInDescription(null, "Search in descriptions"),
        SearchInButtons(null, "Search in buttons"),
        SearchInFacts(null, "Search in facts"),
        SearchInChildren(null, "Search in children"),
        ChildSearchInId(null, "Search in children's ids"),
        ChildDistance(null, "Children's parent distance"),
        ChildSearchInName(null, "Search in children's names"),
        ChildSearchInDescription(null, "Search in children's descriptions"),
        ChildSearchInButtons(null, "Search in children's buttons"),
        ChildSearchInFacts(null, "Search in children's facts"),
        /** User rule 2026-11-06: the search bars added to the window's own, and their formula ([Config.extraQueries]). */
        SearchBars(null, "Search bars"),
        Types(null, "Types"),
        /** User rule 2026-11-04: the type selector offers the page's types alone ([Config.pageTypesOnly]). */
        PageTypes(null, "Only this page's types"),
        /**
         * The Search window's own Reset ([resetConfig]): back to the configuration it opened with, else the whole
         * configuration cancelled. Listed here because every configuration of the Search window is — and it is not the
         * Configuration Search window's own Reset, which clears that window's search.
         */
        ResetSearch(null, "Reset"),
        /** The search bar's completion list ([Config.completion]). */
        CompletionList(null, "Completion list"),
        SortResults(null, "Sort by", sorts = true),
        /** The calendar filter ([Filters.calendarAddOn]): about every row, so in the General section. */
        CalendarAdd(null, "Can go on the calendar at"),
        /** The "is on the calendar at" filter ([Filters.calendarAtOn]): the calendar's "edit…". */
        CalendarAt(null, "Is on the calendar at"),
        /** User rule 2026-11-27: only the rows dated on the weekdays checked ([Filters.datedOnDays], [dateOf]). */
        DatedOnDays(null, "Dated on"),
        /**
         * User request 2026-11-28 (walked: *"what I changed yesterday"*, which "Dated on"'s weekdays answered with every
         * other week's same day too): only the rows dated from an instant ([Filters.datedFrom]) — its drop-down fills both
         * bounds with a span (today, yesterday…) — and until one ([Filters.datedUntil]). Two rows, as the Claude Code logs'
         * "Written from" and "Written until": one row holds one instant ([SettingRowHeightTest]).
         */
        DatedFrom(null, "Dated from"),
        DatedUntil(null, "Dated until"),
        /**
         * User request 2026-11-28 (*"the rows with a check box the user checked on a Sunday"*, walked as a new user would):
         * only the rows whose check box was checked on one of the weekdays checked ([Filters.checkedOnDays], [checksOf]).
         */
        CheckedOnDays(null, "Checked on"),
        /**
         * User request 2026-11-28 (*"a title that starts with the letter d and the 5th letter is h"*, walked as a new user
         * would): only the rows whose name, id or list row ([Filters.lettersIn]) has the letters typed in numbered boxes at
         * their places ([Filters.letters], [lettersAnswer]) - no regular expression to know.
         */
        LettersAt(null, "Letters at places"),
        /**
         * User 2026-12-01 (*"A would show between 3 and 54 rows if it was open right now"*): only the contexts whose list -
         * their own, or the one their ▾ opens from - holds so many rows now ([Filters.rowsListedFrom], [contextRows]).
         */
        RowsListed(null, "Rows it lists"),
        /** User 2026-12-01: only the contexts whose ▾ is given one of the categories checked ([Filters.arrowCategories]). */
        ArrowCategory(null, "Its ▾ has the category"),
        /** User 2026-12-01: a text at the left of one row of the list, by its place ([Config.rowText]). */
        RowText(null, "Text at the left of a row"),
        /** The elements kept out of the list ([Filters.excludedElements]) and those always in it ([Filters.includedElements]). */
        ExcludedElements(null, "Excluded elements"),
        /**
         * User rule 2026-11-29 (*"since the list in the added elements list section is a list like any other, what is in the
         * list only depends on its search configurations"*): only the elements added in one window ([Filters.addedIn]).
         */
        AddedIn(null, "Added in window"),
        /** User 2026-12-05: only the actions on the elements added in a window ([Filters.actionsOf]). */
        ActionsOf(null, "Actions of window"),
        /** User 2026-12-09: only the items of a left-side menu ([Filters.menuOf]). */
        MenuOf(null, "In the left-side menu of"),
        /** User 2026-12-09: only the entries the field that opened the window gives ([Filters.optionsOf]). */
        OptionsOf(null, "Entries of its field"),
        /** User 2026-12-09: only the tasks the field that opened the window can take ([Filters.pickable]). */
        Pickable(null, "Can be picked here"),
        /** User 2026-12-16: only the intervals of an element included in no other ([Filters.notIncludedInOthers]). */
        NotIncludedInOthers(Kind.Interval, "Not included in others"),
        /** User 2026-12-16: a check box at the left of each row, checked while the row is an added element ([Config.checkBoxes]). */
        CheckBoxes(null, "Check boxes"),
        /**
         * User 2026-12-09 (docs/general/window_row.md: *"a search bar row at the top"*): **the rows pinned at the top of the list**, the
         * search bar's row first where it is one ([Config.pinned]). The filters start after them unless their row says
         * otherwise ([Config.filtersFrom]).
         */
        PinnedRows(null, "Rows pinned at the top"),
        /** User 2026-12-09: an action row pinned while the added elements answer a condition ([Config.pinWhen]). */
        PinWhen(null, "Pinned by the added elements"),

        /** User 2026-12-12: the bar in edit mode as the window appears from its caller ([Config.barInEditMode]). */
        BarInEditMode(null, "Search bar in edit mode on opening"),
        /** User request 2026-11-29: whether the element carries a category at all, whatever its type ([Filters.hasCategory]). */
        HasCategory(null, "Has a category"),
        IncludedElements(null, "Included elements"),
        /** User rule 2026-11-12: only the elements with no parent of the checked kinds ([Filters.noParentOfKinds]). */
        NoParentOfKinds(null, "Has no parent of the types"),
        /** User rule 2026-11-12: only the parents of the given elements ([Filters.parentsOf]): the "List of parents". */
        ParentsOf(null, "Parents of"),
        /** User request 2026-11-28: only the direct children of the given elements ([Filters.childrenOf]). */
        ChildrenOf(null, "Children of"),
        /**
         * User request 2026-11-28: only the elements a history unit changed from / until an instant ([Filters.changedFrom],
         * [Filters.changedUntil]) - its drop-down fills both with a span, as "Dated from"'s does.
         */
        ChangedFrom(null, "Changed from"),
        ChangedUntil(null, "Changed until"),
        /** User rule 2026-11-13: how far above those elements a parent may stand ([Filters.parentDistance]): an integer. */
        ParentDistance(null, "Parent distance"),
        /** User rule 2026-11-20: the tasks the evolutions' "involvement" order is measured against ([Filters.involvementOf]). */
        InvolvementOf(null, "Involvement of"),
        /** User rule 2026-11-12: the results grouped by the added elements they involve ([Config.actionsGrouped]). */
        GroupByAddedElements(null, "Group by added elements"),
        /** User rule 2026-11-12: the top rows of the results open by default, not their children ([Config.actionsExpanded]). */
        ExpandResults(null, "Expand the results"),
        /** Whether an expanded result row shows its element or task children ([Config.showExpandedChildren]). */
        ShowExpandedChildren(null, "Children under the row, shifted right"),
        /** User rule 2026-11-27: the rows laid out as a tree to navigate ([Config.navigationTree]). */
        NavigationTree(null, "Tree to navigate"),
        /** User 2026-12-22: the rows laid out by their categories, in place of parents and children ([Config.categoryTree]). */
        CategoryTree(null, "Minimum-node category DAG"),
        /** User 2026-12-27: the order of that tree's categories ([Config.categoryOrder]). */
        CategoryOrder(null, "Order of the categories"),
        /** User 2026-12-27: where a row's arrow shows its sub-list ([Config.expandInPopup]). */
        ExpandInPopup(null, "Expand in a pop-up window"),
        /**
         * `docs/general/window_row.md` § *Caller*: *"the search configuration of the pop-up has in "Currently on" a row that says it is the
         * children of the element according to the current DAG"* ([Config.treeRoot]).
         */
        ChildrenInDag(null, "Children in the current DAG"),
        /** User rule 2026-11-12: the search bar sorts and hides nothing ([Config.actionSearchSortsOnly]). */
        SearchSortsOnly(null, "Search sorts, hides nothing"),
        /**
         * The rows are dragged instead of pressed: a press activates nothing, and the order the user drags them into is
         * kept ([Config.menuCustomizing]). User rule 2026-11-14: named for what it does, not for the left-side menu —
         * the one list that honours it so far, whose tree shows it in "Relevant here" ([configurationTree]'s `relevant`).
         */
        MenuCustomizing(null, "Arrange by dragging"),
        /** User rule 2026-11-12: a button on every element to drop it ([Config.dropButtons]). */
        DropButtons(null, "A drop button per element"),
        /** User rule 2026-11-29: the rows act as the window's added elements ([Config.addedListMode]). */
        AddedListMode(null, "Added elements list"),
        /** User 2026-12-05: a click adds the row's element, a second takes it out ([Config.clickAdds]). */
        ClickAdds(null, "A click adds the row"),
        /** User rule 2026-11-19: the menu button that opened the window keeps its open rows ([Config.buttonFollowsExpansion]). */
        ButtonFollowsExpansion(null, "Button saves open rows"),
        /** User rule 2026-11-25: the horizontal separators between groups of rows ([Config.separators]). */
        Separators(null, "Separators between groups"),
        /** User rule 2026-11-27: a right-click checks a row alone ([Config.rightClickChecksAlone]). */
        RightClickChecksAlone(null, "Right-click checks it alone"),
        /** User 2026-12-20: the calendar's drag choice — a check box and an arrow on each row ([Config.userDragOnCalendarOption]). */
        UserDragOnCalendarOption(null, "User drag on calendar option"),
        /** User rule 2026-11-27: the size a window of the context opens at ([Config.size], [WindowSize]). */
        Size(null, "Size"),
        /** User rule 2026-11-25: the entries a menu lists, in order ([Config.entries]). */
        Entries(null, "Entries, in order"),
        TaskSort(Kind.Task, "Sort by", sorts = true),
        CategorySort(Kind.Category, "Sort by", sorts = true),
        PeriodSort(Kind.RestrictivePeriod, "Sort by", sorts = true),
        AlarmSort(Kind.Alarm, "Sort by", sorts = true),
        TimerSort(Kind.Timer, "Sort by", sorts = true),
        ChronoSort(Kind.Chrono, "Sort by", sorts = true),
        QuotaSort(Kind.Quota, "Sort by", sorts = true),
        ReminderSort(Kind.Reminder, "Sort by", sorts = true),
        BlockSort(Kind.CalendarBlock, "Sort by", sorts = true),
        HistorySort(Kind.HistoryUnit, "Sort by", sorts = true),
        NotificationSort(Kind.Notification, "Sort by", sorts = true),
        RelationSort(Kind.TaskRelation, "Sort by", sorts = true),
        ShortcutSort(Kind.Shortcut, "Sort by", sorts = true),
        WorkplaceSetupSort(Kind.WorkplaceSetup, "Sort by", sorts = true),
        MdSort(Kind.Md, "Sort by", sorts = true),
        AudioSort(Kind.Audio, "Sort by", sorts = true),
        PlaylistSort(Kind.Playlist, "Sort by", sorts = true),
        PresenceEvolutionSort(Kind.PresenceEvolution, "Sort by", sorts = true),
        MinimumEvolutionSort(Kind.MinimumEvolution, "Sort by", sorts = true),
        AppSettingSort(Kind.AppSetting, "Sort by", sorts = true),
        CalendarSort(Kind.Calendar, "Sort by", sorts = true),
        WindowSort(Kind.Window, "Sort by", sorts = true),
        CreationSort(Kind.Creation, "Sort by", sorts = true),
        PromptSort(Kind.ClaudePrompt, "Sort by", sorts = true),
        AnswerSort(Kind.ClaudeAnswer, "Sort by", sorts = true),
        ReasoningSort(Kind.ClaudeReasoning, "Sort by", sorts = true),
        SearchConfigurationSort(Kind.SearchConfiguration, "Sort by", sorts = true),
        /** User rule 2026-11-12: a drop-down's options, sorted as any kind's rows are. */
        OptionSort(Kind.Option, "Sort by", sorts = true),
        /** User rule 2026-11-13: a list of integers, sorted as any kind's rows are. */
        IntegerSort(Kind.Integer, "Sort by", sorts = true),
        /** User rule 2026-11-12: the actions section's rows, sorted as any kind's rows are. */
        ActionSort(Kind.Action, "Sort by", sorts = true),
        /** User rule 2026-11-22: what a row shows, in which order ([Config.rowLayout]); every row's since 2026-11-29. */
        RowLayout(null, "Row layout"),
        TaskInTree(Kind.Task, "In a task tree"),
        /** User rule 2026-11-14: only the roots of the trees ([Filters.taskTreeRoot]). */
        TaskTreeRoot(Kind.Task, "Root of a tree"),
        TaskSchedulable(Kind.Task, "Schedulable"),
        TaskCategory(Kind.Task, "Category"),

        TaskOnCalendar(Kind.Task, "On the calendar"),
        TaskBoxesFrom(Kind.Task, "Every box from"),
        TaskBoxesUntil(Kind.Task, "Every box until"),
        CategoryHasRules(Kind.Category, "Has rules"),
        PeriodOriginSetting(Kind.RestrictivePeriod, "Default periods"),
        /** Only the periods drawn one way ([Filters.periodDrawing]). */
        PeriodDrawingSetting(Kind.RestrictivePeriod, "Drawing"),
        /** Only the periods a task has so much resilience to ([Filters.periodResilience]). */
        PeriodResilienceSetting(Kind.RestrictivePeriod, "Resilience of a task"),
        PeriodOnCalendar(Kind.RestrictivePeriod, "On the calendar"),
        PeriodBoxesFrom(Kind.RestrictivePeriod, "Every box from"),
        PeriodBoxesUntil(Kind.RestrictivePeriod, "Every box until"),
        AlarmStateSetting(Kind.Alarm, "State"),
        AlarmDays(Kind.Alarm, "Rings on"),
        TimerStateSetting(Kind.Timer, "State"),
        ChronoStateSetting(Kind.Chrono, "State"),
        QuotaRepeatsSetting(Kind.Quota, "Repeats"),
        ReminderRepeatsSetting(Kind.Reminder, "Repeats"),
        /** The elements whose blocks are listed ([Filters.blocksOf]). */
        BlockElements(Kind.CalendarBlock, "Blocks of"),
        HistoryCategorySetting(Kind.HistoryUnit, "Category"),
        HistoryWindowSetting(Kind.HistoryUnit, "Made in"),
        /** User rule 2026-11-22: one window, by its id ([Filters.historyMadeInWindow]). */
        HistoryMadeInWindowSetting(Kind.HistoryUnit, "Made in window"),
        HistoryUndoneSetting(Kind.HistoryUnit, "Undone"),
        HistoryChangedKindsSetting(Kind.HistoryUnit, "Changed element types"),
        HistoryChangedElementSetting(Kind.HistoryUnit, "Changed element"),
        /**
         * User request 2026-11-28 (*"the sorted history units about window opening or closing"*, walked as a new user
         * would): only the units that opened, closed, minimized… a window, as checked ([Filters.windowChanges]).
         */
        HistoryWindowChangeSetting(Kind.HistoryUnit, "What was done to a window"),
        /** What the notification came from ([Filters.notificationSources]). */
        NotificationSourceSetting(Kind.Notification, "From"),
        RelationSectionSetting(Kind.TaskRelation, "Section"),
        ShortcutReboundSetting(Kind.Shortcut, "Rebound"),
        WindowStatusSetting(Kind.Window, "State"),
        /** User rule 2026-12-16: the windows of this device or of the account's other devices ([Filters.windowDevice]). */
        WindowDeviceSetting(Kind.Window, "Device"),
        WindowDuplicatesSetting(Kind.Window, "Duplicates"),
        /** User rule 2026-11-22: the types a window's search configuration lists ([Filters.windowListedKinds]). */
        WindowListedKindsSetting(Kind.Window, "Lists types"),
        /** The Claude Code logs' filters ([Filters.claudeProject], [Filters.claudeFrom], [Filters.claudeUntil]). */
        PromptProject(Kind.ClaudePrompt, "Project"),
        PromptFrom(Kind.ClaudePrompt, "Written from"),
        PromptUntil(Kind.ClaudePrompt, "Written until"),
        AnswerProject(Kind.ClaudeAnswer, "Project"),
        AnswerFrom(Kind.ClaudeAnswer, "Written from"),
        AnswerUntil(Kind.ClaudeAnswer, "Written until"),
        ReasoningProject(Kind.ClaudeReasoning, "Project"),
        ReasoningFrom(Kind.ClaudeReasoning, "Written from"),
        ReasoningUntil(Kind.ClaudeReasoning, "Written until"),
    }

    /**
     * User rule 2026-11-13: **the four categories of search configuration, by what one does to the result list** of the
     * window it is a configuration of: it keeps rows out ([Filter]), orders them ([Sort]), changes how every row is
     * drawn ([Display]), or changes the children the rows have in that list ([Children]).
     */
    enum class SettingRole(val label: String) {
        Filter("filter"),
        Sort("sort"),
        Display("display"),
        Children("children"),

        /**
         * User rule 2026-11-13, the fifth: a search configuration that **has search configuration children and changes
         * nothing itself** — a node of the configurations tree ("Recently changed", "Sorting", a page, a type).
         */
        Group("group"),
    }

    /**
     * The category of [setting] ([SettingRole]) — the one statement of it. A "Sort by" sorts, and so does the bar that
     * only sorts; what groups the rows or opens them is about their children; a button on every row, or what the bar
     * offers, is display; every other one narrows the list. Null for the one that is a command and no state: Reset.
     */
    fun roleOf(setting: Setting): SettingRole? =
        when {
            setting.sorts || setting == Setting.SearchSortsOnly -> SettingRole.Sort
            setting == Setting.GroupByAddedElements || setting == Setting.ExpandResults || setting == Setting.ShowExpandedChildren ||
                setting == Setting.NavigationTree || setting == Setting.CategoryTree || setting == Setting.CategoryOrder || setting == Setting.ExpandInPopup || setting == Setting.ChildrenInDag -> SettingRole.Children
            setting == Setting.DropButtons || setting == Setting.CompletionList || setting == Setting.MenuCustomizing ||
                setting == Setting.ButtonFollowsExpansion || setting == Setting.RowLayout || setting == Setting.Separators || setting == Setting.Entries ||
                setting == Setting.RightClickChecksAlone || setting == Setting.UserDragOnCalendarOption || setting == Setting.Size || setting == Setting.AddedListMode || setting == Setting.ClickAdds ||
                setting == Setting.RowText || setting == Setting.PinnedRows || setting == Setting.PinWhen ||
                setting == Setting.BarInEditMode || setting == Setting.CheckBoxes -> SettingRole.Display
            setting == Setting.ResetSearch -> null
            else -> SettingRole.Filter
        }

    /**
     * The search configurations currently enabled by [config]. This deliberately includes filters, sorting and
     * presentation/children switches, but not the search text or the selected types: those describe the input and
     * scope of the window rather than an enabled result-list behavior.
     */
    /**
     * The info bubble of a filter of one type or a few (anomaly 2026-11-15: *"add info bubble if necessary to clear
     * ambiguity"*): set, it keeps those types' elements alone ([Filters.onlyKinds]). Null for a configuration of the
     * whole search.
     */
    fun filterHint(settings: List<Setting>): String? {
        if (settings.any { roleOf(it) != SettingRole.Filter }) return null
        val kinds = settings.mapNotNull { it.section }.distinct()
        if (kinds.isEmpty()) return null
        val label = settings.first().label
        val what = when (kinds.size) {
            1 -> "the ${kinds[0].plural}"
            else -> "the " + kinds.dropLast(1).joinToString(", ") { it.plural } + " and the " + kinds.last().plural
        }
        return "Set, \"$label\" lists only $what it holds for: no element of another type."
    }

    fun activeSettings(config: Config?): List<Setting> {
        config ?: return emptyList()
        return (filtersOn(config) + ownSettingsOn(config)).distinct()
    }

    /**
     * User rule 2026-11-27 (*"for any row, the user wants to see its state everywhere in the app"*): **what [setting] holds in
     * [config]** where it is on — its filter's fields ([Filters.valueOf]), or the window's own field ([ownSettingsOn]'s).
     * Null where being on is all there is to it. What "State in each context" groups the contexts by, beside on / off.
     */
    fun settingValue(config: Config, setting: Setting): Any? =
        when (setting) {
            Setting.Types -> config.kinds.toSet()
            Setting.PageTypes -> config.kinds.toSet()
            Setting.SortResults -> config.sorts.filter { it.kind == null }
            Setting.CompletionList -> config.completion
            Setting.Entries -> config.entries
            Setting.Size -> config.size
            Setting.RowLayout -> config.rowLayout
            Setting.ShowExpandedChildren -> config.showExpandedChildren
            Setting.CategoryOrder -> config.categoryOrder
            Setting.ChildrenInDag -> config.treeRoot
            Setting.RowText -> config.rowText
            Setting.PinnedRows -> config.pinned
            Setting.PinWhen -> config.pinWhen
            Setting.BarInEditMode -> config.barInEditMode
            Setting.CheckBoxes -> config.checkBoxes
            else ->
                if (setting.sorts && setting.section != null) config.sorts.filter { it.kind == setting.section }
                else config.filters.valueOf(setting)
        }

    /** The filters [config] sets, "Where to search" included: what [activeSettings] and [contextSettings] both read. */
    private fun filtersOn(config: Config): List<Setting> =
        Setting.entries.filter { config.filters.isOn(it) && it !in CLAUDE_SETTING_ECHOES } + whereSettingsOn(config.filters)

    /**
     * **The window's own settings [config] has on** — no filter: what it lists and how, its display. The ONE list "Currently
     * on" ([activeSettings]) and "Default for this" ([contextSettings]) read (anomaly 2026-11-19: *"'Menu keeps open rows' is
     * in 'Currently on' but not in 'Default for this'"* — the second kept a list of its own, three of these long).
     */
    private fun ownSettingsOn(config: Config): List<Setting> =
        listOfNotNull(
            // User rule 2026-11-16 (*"If nothing is on … what is shown in down arrow is random, right?"*): what orders the
            // list and what it lists are on wherever they are not a plain Search window's ([Config]'s defaults).
            // User rule 2026-11-26 (*"A search window with every search configuration off is supposed to list every single
            // element of the app"*): the types are on while one the selector offers is unchecked — every type checked is
            // none set. Before, they were on wherever they differed from a plain [Config]'s, the tasks alone.
            Setting.Types.takeIf { !config.kinds.containsAll(config.offeredKinds) },
            Setting.PageTypes.takeIf { config.pageTypesOnly && config.offeredKinds.size < Kind.entries.size },
            // Anomaly 2026-11-20 (*"in 'Currently on', I don't understand 'sort by [relevance]'"*): "Sort results" draws
            // the methods about every row alone, so it is on for those; a kind's own methods are its own "Sort by", on
            // when one is in the sorting (the evolutions' "involvement" was in none of "Currently on").
            Setting.SortResults.takeIf { config.sorts.filter { it.kind == null }.let { whole -> whole.isNotEmpty() && whole != DEFAULT_SORTS } },
        ) + Setting.entries.filter { s -> s.sorts && s.section != null && config.sorts.any { it.kind == s.section } } + listOfNotNull(
            Setting.CompletionList.takeIf { config.completion != null },
            Setting.ExpandResults.takeIf { config.actionsExpanded },
            // (in a pop-up window instead: "Expand in a pop-up window" says it)
            Setting.ShowExpandedChildren.takeIf { config.showExpandedChildren && !config.expandInPopup },
            Setting.NavigationTree.takeIf { config.navigationTree },
            Setting.CategoryTree.takeIf { config.categoryTree },
            Setting.CategoryOrder.takeIf { config.categoryOrder.isNotEmpty() },
            Setting.ExpandInPopup.takeIf { config.expandInPopup },
            Setting.ChildrenInDag.takeIf { config.treeRoot != null },
            Setting.SearchSortsOnly.takeIf { !config.actionSearchSortsOnly },
            Setting.MenuCustomizing.takeIf { config.menuCustomizing },
            Setting.DropButtons.takeIf { config.dropButtons },
            Setting.AddedListMode.takeIf { config.addedListMode },
            Setting.ClickAdds.takeIf { config.clickAdds },
            Setting.ButtonFollowsExpansion.takeIf { config.buttonFollowsExpansion },
            Setting.Separators.takeIf { config.separators },
            Setting.RightClickChecksAlone.takeIf { config.rightClickChecksAlone },
            Setting.UserDragOnCalendarOption.takeIf { config.userDragOnCalendarOption },
            Setting.Size.takeIf { config.size != null },
            Setting.Entries.takeIf { config.entries.isNotEmpty() },
            Setting.RowLayout.takeIf { config.rowLayout.isNotEmpty() },
            Setting.RowText.takeIf { config.rowText != null },
            // docs/general/window_row.md: *"in the default search configuration of a window A that is the added elements list section of the
            // window W, we can find [...] a search bar row at the top"*: the bar is a row its configuration pins, said as any.
            Setting.PinnedRows.takeIf { config.pinned.isNotEmpty() },
            Setting.PinWhen.takeIf { config.pinWhen.isNotEmpty() },
            Setting.BarInEditMode.takeIf { config.barInEditMode },
            Setting.CheckBoxes.takeIf { config.checkBoxes },
        )

    /**
     * User rule 2026-11-13: **the search configurations a context is about** — what the window was opened with
     * ([opened]) says it: the filters it set, and what goes with them (the "List of parents" asks the parents of some
     * elements, so how far above them comes first; its drop buttons). They come first in the tree's "Relevant here"
     * ([configurationTree]), before what is on now ([activeSettings]). None for a window opened on nothing.
     */
    fun contextSettings(opened: Config?, relevant: List<Setting> = emptyList()): List<Setting> {
        opened ?: return relevant
        val on = filtersOn(opened)
        val first = listOfNotNull(
            Setting.ParentDistance.takeIf { opened.filters.parentsOf.isNotEmpty() },
            Setting.DropButtons.takeIf { opened.dropButtons },
        )
        // Its own settings, as "Currently on" reads them ([ownSettingsOn]): what it lists and in what order, where not a
        // plain Search window's (user rule 2026-11-16), last.
        val shape = setOf(Setting.Types, Setting.SortResults)
        val own = ownSettingsOn(opened)
        return (relevant + first.take(1) + on + first.drop(1) + own.filter { it !in shape } + own.filter { it in shape }).distinct()
    }

    /**
     * User rule 2026-11-16: **what of "Where to search" is set otherwise than by default** — a part checked that is not
     * by default ([DEFAULT_SEARCH_IN]: the name), and the children's parent distance once it is not 1. A part unchecked
     * is off, so not "on": the name, by default checked, is no news.
     *
     * User 2026-11-27 (*"A search configuration element that matches with everything shouldn't be put in 'Currently on' or
     * 'Default for this'"*): what changes no match is not on — a part of the children while the children are not searched
     * ([fieldsMatch] reads them only then), and the children searched in none of their parts.
     */
    fun whereSettingsOn(filters: Filters): List<Setting> =
        WHERE_SETTINGS.filter { setting ->
            val searchesChildren = filters.searchChildren && filters.childSearchIn.isNotEmpty()
            when (setting) {
                Setting.SearchInChildren -> searchesChildren
                Setting.ChildDistance -> searchesChildren && filters.childDistance != 1
                in CHILD_WHERE_SETTINGS -> searchesChildren && filters.searches(setting) == true && Filters().searches(setting) != true
                else -> filters.searches(setting) == true && Filters().searches(setting) != true
            }
        }

    /** "Where to search"'s parts of the children: asked only while the children are searched ([Filters.searchChildren]). */
    private val CHILD_WHERE_SETTINGS: Set<Setting> = setOf(
        Setting.ChildSearchInId, Setting.ChildSearchInName, Setting.ChildSearchInDescription, Setting.ChildSearchInButtons,
        Setting.ChildSearchInFacts,
    )

    /** "Where to search"'s configurations ([CONFIGURATION_LAYOUT]'s "find/where"). */
    val WHERE_SETTINGS: List<Setting> = listOf(
        Setting.SearchInId, Setting.SearchInName, Setting.SearchInDescription, Setting.SearchInButtons, Setting.SearchInFacts,
        Setting.SearchInChildren, Setting.ChildSearchInId, Setting.ChildDistance, Setting.ChildSearchInName,
        Setting.ChildSearchInDescription, Setting.ChildSearchInButtons, Setting.ChildSearchInFacts,
    )

    /**
     * User rule 2026-11-14, "Arrange by dragging": [results] in the order the user dragged them into ([Config.arranged])
     * — those it names first, in its order; the others after, in the list's own.
     */
    /**
     * User rule 2026-11-20: **what the "Presence ratio target evolutions" field of the tasks [taskIds] opens with** — every
     * evolution, sorted by their involvement of those tasks (given to one, then relative to one, then the rest): the sort
     * and the tasks it reads ([Filters.involvementOf]) are configurations of the window, listed in its ▾'s "Currently on"
     * (anomaly 2026-11-20: an order no configuration said was "a fundamental issue").
     */
    fun evolutionsFieldConfig(taskIds: Collection<TaskId>, target: EvolutionTarget = EvolutionTarget.Presence): Config {
        val base = contextDefault(if (target == EvolutionTarget.Minimum) MINIMUM_EVOLUTIONS_CONTEXT else PRESENCE_EVOLUTIONS_CONTEXT)
        return base.copy(filters = base.filters.copy(involvementOf = taskIds.mapTo(LinkedHashSet(), ::taskKey)))
    }

    /** What [evolutionsFieldConfig] holds whatever the tasks: its context's default ([WINDOW_CONTEXTS]). */
    private fun evolutionsFieldDefault(target: EvolutionTarget): Config {
        val kind = evolutionKindOf(target)
        return Config(
            kinds = setOf(kind),
            sorts = listOf(SortMethod(kind, if (target == EvolutionTarget.Minimum) SortKey.MinimumInvolvement else SortKey.EvolutionInvolvement)),
            sortFollowsDefault = false,
        )
    }

    /** The search kind of the evolutions of [target], and back. */
    fun evolutionKindOf(target: EvolutionTarget): Kind = if (target == EvolutionTarget.Minimum) Kind.MinimumEvolution else Kind.PresenceEvolution

    fun evolutionTargetOf(kind: Kind): EvolutionTarget = if (kind == Kind.MinimumEvolution) EvolutionTarget.Minimum else EvolutionTarget.Presence

    fun arrangedResults(results: List<Result>, arranged: List<String>): List<Result> {
        if (arranged.isEmpty()) return results
        val rank = arranged.withIndex().associate { (i, key) -> key to i }
        val (named, rest) = results.partition { keyOf(it) in rank }
        return named.sortedBy { rank.getValue(keyOf(it)) } + rest
    }

    /**
     * The order [arranged] becomes when the rows [moved] (keys, in the list's order) are dropped before [beforeKey] (null:
     * at the end) of [shown], the list's keys as drawn: the shown rows in their new order, then what [arranged] named
     * that is not shown, so a row filtered out keeps its rank among the others when it comes back.
     */
    fun arrangedAfterDrop(shown: List<String>, arranged: List<String>, moved: List<String>, beforeKey: String?): List<String> {
        val movedSet = moved.toSet()
        val rest = shown.filterNot { it in movedSet }
        val at = beforeKey?.let { rest.indexOf(it) }?.takeIf { it >= 0 } ?: rest.size
        val order = rest.subList(0, at) + shown.filter { it in movedSet } + rest.subList(at, rest.size)
        val shownSet = shown.toSet()
        return order + arranged.filterNot { it in shownSet }
    }

    /**
     * User request 2026-11-29: **[config] once the rows [moved] are dropped before [beforeKey]** under "Arrange by dragging"
     * in a list that is no menu: the order dragged ([arrangedAfterDrop]) and its sort, "the order dragged into"
     * ([SortKey.Arranged]), first - so the rows keep their places once dragging is turned off and a press on them works
     * again. Another sort chosen later goes after it; taken out of "Sort by", the list's own order is back.
     */
    fun withArrangedDrop(config: Config, shown: List<String>, moved: List<String>, beforeKey: String?): Config {
        val arranged = SortMethod(null, SortKey.Arranged)
        val sorts = if (config.sorts.firstOrNull()?.sameMethod(arranged) == true) config.sorts else listOf(arranged) + config.sorts.filterNot { it.sameMethod(arranged) }
        return config.copy(arranged = arrangedAfterDrop(shown, config.arranged, moved, beforeKey), sorts = sorts, sortFollowsDefault = false)
    }

    /** The Claude kinds' filters but the prompt's: the same three filters, listed again under another kind. */
    val CLAUDE_SETTING_ECHOES: Set<Setting> by lazy {
        setOf(
            Setting.AnswerProject, Setting.AnswerFrom, Setting.AnswerUntil,
            Setting.ReasoningProject, Setting.ReasoningFrom, Setting.ReasoningUntil,
        )
    }

    /**
     * What the Configuration Search window lists, section by section: the general settings first, then one
     * section per kind in the drop-down's order, each holding the settings whose label contains [query]. A kind
     * outside [kinds] has no section, and neither has one outside [onlyKinds] when that is given (the "only
     * the kinds of the Search window's results" button) — except, when [filtersOn] is given (the "filters that
     * are on" button), for the filters of that kind that are on: those stay listed, alone in their section, so
     * the filter that emptied its own type out of the results can still be turned back off. The general section
     * is about the whole search, so it is never cut by kind. An empty section is dropped.
     */
    /** A node of the configurations tree ([configurationTree]). */
    sealed interface ConfigurationNode {
        val label: String
    }

    /**
     * An end node: one configuration of the window, drawn as its control. [qualified] where it stands among the
     * configurations of other types ("Recently changed", "Sorting"): its label then begins with its type's name, or
     * twenty-eight rows would all read "Sort by".
     */
    data class ConfigurationLeaf(
        val setting: Setting,
        val qualified: Boolean = false,
        /**
         * User rule 2026-11-16 (*"This search configuration will show in its row the path search > where to search"*):
         * where a configuration stands away from its own category — "Recent", "Currently on", "Default for this", the
         * root's flat list — its row says the way to that category ([homePathOf]); none where it stands in it.
         */
        val pathed: Boolean = false,
        /** User 2026-12-18: its way in the tree as the user reshaped it; null: its place in the code's ([homePathOf]). */
        val at: List<String>? = null,
    ) : ConfigurationNode {
        /** The categories above the configuration's own place, root first: shown above its name where [pathed]. */
        val path: List<String> get() = if (pathed) at ?: homePathOf(setting) else emptyList()

        override val label: String
            get() = when {
                pathed -> (path + treeLabelOf(setting)).joinToString(TREE_PATH_SEPARATOR)
                qualified -> setting.section?.let { treeNameOf(it) + ": " + setting.label } ?: treeLabelOf(setting)
                else -> treeLabelOf(setting)
            }

        /** Its name alone, the [path] drawn apart above it. */
        val name: String get() = if (pathed) treeLabelOf(setting) else label
    }

    /** What stands between two categories of a path ([ConfigurationLeaf.path]). */
    const val TREE_PATH_SEPARATOR: String = " › "

    /**
     * User rule 2026-11-14 (*"The width is too big"*): what a type is called before a configuration's name in the tree
     * — its plural, or a shorter word where that one is long ("restrictive periods: Resilience of a task" set the width
     * of the whole label column).
     */
    fun treeNameOf(kind: Kind): String =
        when (kind) {
            Kind.RestrictivePeriod -> "periods"
            Kind.CalendarBlock -> "blocks"
            Kind.Interval -> "intervals"
            Kind.IntervalBound -> "bounds"
            Kind.HistoryUnit -> "history"
            Kind.Shortcut -> "shortcuts"
            Kind.WorkplaceSetup -> "setups"
            Kind.PresenceEvolution -> "evolutions"
            Kind.MinimumEvolution -> "minimum evolutions"
            Kind.ClaudeReasoning -> "reasoning"
            Kind.SearchConfiguration -> "configurations"
            else -> kind.plural
        }

    /**
     * A row of the ▾'s list that is no search configuration — its own search checks other types too (user rule
     * 2026-11-16: the ▾ is a Search window like any): drawn as a row of its kind, with no children in the tree.
     */
    data class ConfigurationOther(val result: Result) : ConfigurationNode {
        override val label: String get() = result.name
    }

    /**
     * User 2026-11-27: **the row [node] is**, as a Search window lists it and the ▾ tree draws it — a
     * [Kind.SearchConfiguration] row named as the tree names it; another type's row as it is (a task as an element row).
     */
    fun configurationRowOf(node: ConfigurationNode): ItemResult =
        when (node) {
            is ConfigurationOther -> elementRowOf(node.result)
            else -> ItemResult(Kind.SearchConfiguration, configurationRowId(node), node.label, "")
        }

    /**
     * The element the tree's row of [node] stands for, as drawn and added ([configurationRowOf]): a category of the root's
     * flat list is that category again ([FLAT_NODE_PREFIX] dropped), and is added as it.
     */
    fun configurationElementOf(node: ConfigurationNode): ItemResult =
        configurationRowOf(node).let { row ->
            if (node is ConfigurationCategory) row.copy(id = CONFIGURATION_NODE_PREFIX + node.id.removePrefix(FLAT_NODE_PREFIX)) else row
        }

    /** [row] as an element's row draws it ([ItemResultRow]): a task by its title, under its key ([keyOf]). */
    fun elementRowOf(row: Result): ItemResult =
        when (row) {
            is ItemResult -> row
            is TaskResult -> ItemResult(Kind.Task, row.taskId.value, row.title, "")
        }

    /** The id of the [Kind.SearchConfiguration] row [node] is: a configuration's name, a category's node id. */
    fun configurationRowId(node: ConfigurationNode): String =
        when (node) {
            is ConfigurationLeaf -> node.setting.name
            is ConfigurationCategory -> CONFIGURATION_NODE_PREFIX + node.id
            is ConfigurationOther -> keyOf(node.result)
        }

    /**
     * User rule 2026-11-16: **a configurations tree as a Search window lists it** — every node a [Kind.SearchConfiguration]
     * row named as the tree names it, and what a category holds its rows' children ([ConfigurationRows]).
     */
    class ConfigurationTreeRows(tree: List<ConfigurationNode>) {
        /** Every node of the tree by row id, the first met top down: the tree's order. */
        private val byId = LinkedHashMap<String, ConfigurationNode>()

        /** By parent key, its children by row id, in its order: a configuration is drawn as it stands under its parent. */
        private val under = HashMap<String, LinkedHashMap<String, ConfigurationNode>>()

        /** By element key, its parents in this tree — the root's children have [CONFIGURATION_ROOT_KEY]. */
        private val parents = HashMap<String, MutableSet<String>>()

        init {
            val walked = HashSet<String>()
            fun walk(parentKey: String, nodes: List<ConfigurationNode>) {
                for (node in nodes) {
                    if (node is ConfigurationOther) continue
                    val id = configurationRowId(node)
                    if (id !in byId) byId[id] = node
                    under.getOrPut(parentKey, ::LinkedHashMap).let { if (id !in it) it[id] = node }
                    parents.getOrPut(Kind.SearchConfiguration.name + "/" + id, ::LinkedHashSet).add(parentKey)
                    if (node is ConfigurationCategory && walked.add(id)) walk(Kind.SearchConfiguration.name + "/" + id, node.children)
                }
            }
            walk(CONFIGURATION_ROOT_KEY, tree)
        }

        fun rowsOf(nodes: List<ConfigurationNode>): List<Result> =
            nodes.filter { it !is ConfigurationOther }.map(::configurationRowOf)

        /**
         * The node of row [id] as it stands under one of [parentKeys] — a configuration says its path at the root's flat
         * list, not in its own category — else as it stands first.
         */
        fun nodeOf(id: String, parentKeys: Set<String>): ConfigurationNode? =
            parentKeys.firstNotNullOfOrNull { under[it]?.get(id) } ?: byId[id]

        /**
         * User 2026-12-18 (docs/general/window_row.md: a window's rows are its search configuration's answer): **every configuration
         * of the tree, each once, with its parents** ([ConfigurationRows]) — what "Children of" ([Filters.childrenOf]) and
         * the other filters keep rows of, as of any element. Laid out for [parentKeys]: their children first, in their order.
         */
        fun of(): ConfigurationRows =
            ConfigurationRows(
                rows = rowsOf(byId.values.toList()),
                childrenOf = { id -> (byId[id] as? ConfigurationCategory)?.children?.let(::rowsOf).orEmpty() },
                parentsOf = { key -> parents[key].orEmpty() },
                rowsUnder = { parentKeys ->
                    val first = parentKeys.flatMap { under[it]?.keys.orEmpty() }.distinct()
                    val firstSet = first.toHashSet()
                    val ids = first + byId.keys.filter { it !in firstSet }
                    ids.mapNotNull { id -> nodeOf(id, parentKeys)?.let(::configurationRowOf) }
                },
            )
    }

    /**
     * User rule 2026-11-16 (*"I want the same logic everywhere, what changes are the default values in search
     * configurations in some contexts"*): **what a pop-up of the ▾ tree lists** — the one [results], under the pop-up's own
     * [search] (its types, bar, where to search, matching, filters, sorting: [CONFIGURATION_SEARCH] by default), over the
     * configurations [level] lays out: the root's ([root]: the search configurations among every type it checks), or a
     * category's children (a given list). Each search configuration row back as its node; another type's row as
     * [ConfigurationOther].
     */
    fun shownConfigurationNodes(
        state: SchedulerState,
        rows: ConfigurationTreeRows,
        search: Config,
        windows: List<WindowEntry> = emptyList(),
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
    ): List<ConfigurationNode> {
        // User 2026-12-18 (docs/general/window_row.md: the states of a window's search configuration rows define what it shows; the
        // caller defines that configuration): **no list is handed in** — every configuration of the tree is an element,
        // and which of them are listed is the search's own "Children of" ([Filters.childrenOf]): the root's for the ▾,
        // its category's for a category's pop-up, whatever the user set it to since.
        val under = search.filters.childrenOf
        val found = results(
            state, search.searchedKinds, search.query,
            filters = search.filters, sorts = search.sorts, windows = windows, claudeLogs = claudeLogs,
            match = search.filters.queryOptions, extraQueries = search.extraQueries, queryFormula = search.queryFormula,
            configurationRows = rows.of(),
        )
        val nodes = found.map { row -> (row as? ItemResult)?.takeIf { it.kind == Kind.SearchConfiguration }?.let { rows.nodeOf(it.id, under) } ?: ConfigurationOther(row) }
        // User rule 2026-11-27 (anomaly the same day: *"Make sure there are not lots of elements in one node"* — the root
        // listed some 140 rows of its flat list under its categories): **the root's flat list is there to be typed into**,
        // so it is listed only while a bar holds text; with none, the root is its categories alone. "Tree to navigate"
        // off, the flat list is all there is: listed as it is.
        val typed = search.query.isNotBlank() || search.extraQueries.any { it.isNotBlank() }
        return if (CONFIGURATION_ROOT_KEY in under && !typed && search.navigationTree) nodes.filterNot(::isFlatEntry) else nodes
    }

    /**
     * A row of the root's flat list ([configurationTree]): a category named by its path ([FLAT_NODE_PREFIX]) or a
     * configuration standing at the root, which is only ever there as part of that list.
     */
    fun isFlatEntry(node: ConfigurationNode): Boolean =
        // A configuration the user put at the root itself is no part of that list ([ConfigurationShape]).
        (node is ConfigurationLeaf && node.pathed) || (node is ConfigurationCategory && node.id.startsWith(FLAT_NODE_PREFIX))

    /** A category of configurations, which reveals [children] on hover. [id] is unique in the tree. */
    data class ConfigurationCategory(val id: String, override val label: String, val children: List<ConfigurationNode>) : ConfigurationNode

    /**
     * User rule 2026-11-28 (the tree the user gave, designed from `search-configurations-for-tree.md`): **one category of
     * the ▾ tree's layout** ([CONFIGURATION_LAYOUT]) — its [id], its name, its info bubble ([nodeDescription]; null: the
     * one its id says, a type's or a page's), and what it holds in order: configurations ([Setting]) and categories.
     */
    class LayoutNode(val id: String, val label: String, val description: String?, val items: List<Any>) {
        /** Every configuration under it, at any depth, each once, in the layout's order. */
        val settings: List<Setting> by lazy {
            items.flatMap { if (it is Setting) listOf(it) else (it as LayoutNode).settings }.distinct()
        }
    }

    private fun node(id: String, label: String, description: String?, vararg items: Any) = LayoutNode(id, label, description, items.toList())

    private fun type(kind: Kind, label: String, vararg items: Any) = LayoutNode("kind/" + kind.name, label, null, items.toList())

    /**
     * User rule 2026-11-28: **the ▾ tree's categories, between "Default for this" and the flat list — the one statement of
     * where each configuration stands** ([configurationTree], [homePathOf], [nodeDescription]). A configuration may stand in
     * several places, wherever a user could look for it; its first place is its home. Every configuration but Reset stands
     * here (`NavigationTreeTest`), and no category holds more than [MAX_TREE_NODE_ROWS] rows.
     */
    val CONFIGURATION_LAYOUT: List<LayoutNode> by lazy {
        listOf(
            node(
                "find", "Find by text", "What the bars hold, what of a row they are matched against, and how.",
                Setting.SearchText, Setting.SearchBars,
                node("find/matching", "Matching", "How the bars match: case, whole words, regular expressions.", Setting.MatchCase, Setting.WholeWord, Setting.Regex),
                node(
                    "find/where", "Where to search", "What of a row the bars are matched against: its name, description, facts, buttons, id, children.",
                    Setting.SearchInName, Setting.SearchInDescription, Setting.SearchInFacts, Setting.SearchInButtons, Setting.SearchInId,
                    node(
                        "find/where/children", "In children", "A row found by its children: which of them, and what of them is read.",
                        Setting.SearchInChildren, Setting.ChildDistance, Setting.ChildSearchInName, Setting.ChildSearchInDescription, Setting.ChildSearchInFacts,
                        Setting.ChildSearchInButtons, Setting.ChildSearchInId,
                    ),
                ),
                Setting.LettersAt, Setting.SearchSortsOnly, Setting.CompletionList,
            ),
            node(
                "which", "Which elements", "Which elements the window lists: their types, the ones taken in or left out, when, and under whom.",
                Setting.Types, Setting.PageTypes, Setting.LettersAt, Setting.RowsListed,
                node(
                    "which/include", "Include & exclude", "The elements listed whatever else is set, those never listed, and those added in a window.",
                    Setting.AddedIn, Setting.ActionsOf, Setting.MenuOf, Setting.OptionsOf, Setting.Pickable, Setting.IncludedElements, Setting.ExcludedElements,
                ),
                // Walked 2026-11-29 (*"every row the user gave a custom category"*): a new user thinks "category", never "child of".
                node(
                    "which/categories", "By category", "The elements carrying a category, or none, or one category's elements, whatever their type.",
                    Setting.HasCategory, Setting.ChildrenOf, Setting.TaskCategory, Setting.ArrowCategory,
                ),
                node(
                    "which/dates", "Date & calendar", "The elements of a day (dated on it — created on it, for an element —, or checked on it), or of a moment of the calendar.",
                    Setting.DatedFrom, Setting.DatedUntil, Setting.DatedOnDays, Setting.ChangedFrom, Setting.ChangedUntil, Setting.CheckedOnDays,
                    Setting.CalendarAt, Setting.CalendarAdd,
                ),
                node(
                    "which/parents", "By parent or child", "The children or the parents of some elements, or the elements with no parent of some types.",
                    Setting.ChildrenOf, Setting.ParentsOf, Setting.ParentDistance, Setting.NoParentOfKinds,
                ),
            ),
            node(
                "order", "Order", "The order of the rows: of every row, and by hand.",
                Setting.SortResults, Setting.SearchSortsOnly, Setting.InvolvementOf, Setting.CategoryOrder, Setting.MenuCustomizing, Setting.Entries,
            ),
            node(
                "display", "Display", "How the window and its rows are drawn, and what pressing them does.",
                // Walked 2026-11-29 (*"customize the display of every row"*): what a row shows is display first, not "Tasks".
                Setting.Size, Setting.RowLayout, Setting.RowText, Setting.PinnedRows, Setting.ExpandResults, Setting.ShowExpandedChildren, Setting.NavigationTree, Setting.CategoryTree,
                Setting.GroupByAddedElements, Setting.PinWhen, Setting.BarInEditMode, Setting.CheckBoxes, Setting.Separators,
                node(
                    "display/interaction", "Interaction & menus", "What a press, a right-click or a drag does on a row, and what a menu lists.",
                    Setting.ClickAdds, Setting.AddedListMode, Setting.MenuCustomizing, Setting.DropButtons, Setting.RightClickChecksAlone, Setting.UserDragOnCalendarOption, Setting.ButtonFollowsExpansion, Setting.ExpandInPopup, Setting.ChildrenInDag, Setting.Entries, Setting.CompletionList,
                ),
            ),
            node(
                "tasks", "Tasks & targets", "The tasks, their categories and relations, the quotas, and the targets that evolve over time.",
                type(
                    Kind.Task, "Tasks",
                    Setting.TaskSort, Setting.RowLayout, Setting.TaskInTree, Setting.TaskTreeRoot, Setting.TaskSchedulable, Setting.TaskCategory, Setting.HasCategory,
                    Setting.ChildrenOf, Setting.TaskOnCalendar,
                    Setting.TaskBoxesFrom, Setting.TaskBoxesUntil,
                ),
                type(Kind.Category, "Categories", Setting.CategorySort, Setting.CategoryHasRules),
                type(Kind.TaskRelation, "Task relations", Setting.RelationSort, Setting.RelationSectionSetting),
                type(Kind.Quota, "Quotas", Setting.QuotaSort, Setting.QuotaRepeatsSetting),
                type(Kind.PresenceEvolution, "Presence ratio evolutions", Setting.PresenceEvolutionSort, Setting.InvolvementOf),
                type(Kind.MinimumEvolution, "Minimum length evolutions", Setting.MinimumEvolutionSort, Setting.InvolvementOf),
            ),
            node(
                "calendar", "Calendar", "What is on the calendar, its blocks, its periods and the tasks it places.",
                Setting.CalendarAt, Setting.CalendarAdd, Setting.DatedOnDays,
                type(Kind.CalendarBlock, "Calendar blocks", Setting.BlockSort, Setting.BlockElements),
                type(Kind.Interval, "Intervals of elements", Setting.NotIncludedInOthers),
                type(Kind.Calendar, "Calendars", Setting.CalendarSort),
                type(
                    Kind.RestrictivePeriod, "Restrictive periods",
                    Setting.PeriodSort, Setting.PeriodOriginSetting, Setting.PeriodDrawingSetting, Setting.PeriodResilienceSetting, Setting.PeriodOnCalendar,
                    Setting.PeriodBoxesFrom, Setting.PeriodBoxesUntil,
                ),
                node("calendar/tasks", "Tasks on calendar", "The tasks the calendar places, and between which days.", Setting.TaskOnCalendar, Setting.TaskBoxesFrom, Setting.TaskBoxesUntil),
            ),
            node(
                "alerts", "Alarms, timers & alerts", "The alarms, timers, chronos and reminders, and the notifications they gave.",
                type(Kind.Alarm, "Alarms", Setting.AlarmSort, Setting.AlarmStateSetting, Setting.AlarmDays),
                type(Kind.Timer, "Timers", Setting.TimerSort, Setting.TimerStateSetting),
                type(Kind.Chrono, "Chronos", Setting.ChronoSort, Setting.ChronoStateSetting),
                type(Kind.Reminder, "Reminders", Setting.ReminderSort, Setting.ReminderRepeatsSetting),
                type(Kind.Notification, "Notifications", Setting.NotificationSort, Setting.NotificationSourceSetting, Setting.DatedFrom, Setting.DatedUntil, Setting.DatedOnDays),
            ),
            node(
                "app", "App & history", "The history of changes, the windows, the keyboard shortcuts and the app's own elements.",
                type(
                    Kind.HistoryUnit, "History",
                    Setting.HistorySort, Setting.HistoryCategorySetting, Setting.HistoryWindowSetting, Setting.HistoryMadeInWindowSetting, Setting.HistoryUndoneSetting,
                    Setting.HistoryWindowChangeSetting, Setting.HistoryChangedKindsSetting, Setting.HistoryChangedElementSetting, Setting.DatedFrom, Setting.DatedUntil,
                    Setting.DatedOnDays, Setting.CheckedOnDays,
                ),
                // "What was done to a window" here too: a user after the windows' history looks under Windows as well.
                type(
                    Kind.Window, "Windows",
                    Setting.WindowSort, Setting.WindowStatusSetting, Setting.WindowDeviceSetting, Setting.WindowDuplicatesSetting, Setting.WindowListedKindsSetting,
                    Setting.HistoryWindowChangeSetting,
                ),
                type(Kind.Shortcut, "Keyboard shortcuts", Setting.ShortcutSort, Setting.ShortcutReboundSetting),
                type(Kind.Md, "Markdown elements", Setting.MdSort),
                type(Kind.Audio, "Audios", Setting.AudioSort),
                type(Kind.Playlist, "Playlists", Setting.PlaylistSort),
                type(Kind.SearchConfiguration, "Search configurations", Setting.SearchConfigurationSort),
                type(Kind.Action, "Actions", Setting.ActionSort),
                type(Kind.Creation, "Creations", Setting.CreationSort),
                type(Kind.Option, "Options", Setting.OptionSort),
                type(Kind.Integer, "Integers", Setting.IntegerSort),
                // Walked 2026-12-01 (*"every context … associated to window B, which opens from the down arrow of window A"*):
                // what a context is found by - its rows, where it opens from, its ▾ - stands under its type.
                type(
                    Kind.Context, "Contexts (where lists open)",
                    Setting.RowsListed, Setting.ArrowCategory, Setting.ChildrenOf, Setting.ParentsOf, Setting.LettersAt, Setting.HasCategory,
                ),
            ),
            node(
                OTHER_PAGES_NODE, "Other pages", null,
                node(
                    "page/$CLAUDE_LOGS_PAGE", "Claude Code logs", null,
                    type(Kind.ClaudePrompt, "Prompts", Setting.PromptSort, Setting.PromptProject, Setting.PromptFrom, Setting.PromptUntil),
                    type(Kind.ClaudeAnswer, "Answers", Setting.AnswerSort, Setting.AnswerProject, Setting.AnswerFrom, Setting.AnswerUntil),
                    type(Kind.ClaudeReasoning, "Reasoning chains", Setting.ReasoningSort, Setting.ReasoningProject, Setting.ReasoningFrom, Setting.ReasoningUntil),
                    Setting.DatedOnDays,
                ),
                node(
                    "page/$SETTINGS_PAGE", "Settings", null,
                    type(Kind.AppSetting, "App settings", Setting.AppSettingSort),
                    type(Kind.WorkplaceSetup, "Workplace setups", Setting.WorkplaceSetupSort),
                ),
            ),
        )
    }

    /** Every category of [CONFIGURATION_LAYOUT], by id. */
    private val LAYOUT_BY_ID: Map<String, LayoutNode> by lazy {
        val out = LinkedHashMap<String, LayoutNode>()
        fun walk(n: LayoutNode) {
            out[n.id] = n
            n.items.filterIsInstance<LayoutNode>().forEach(::walk)
        }
        CONFIGURATION_LAYOUT.forEach(::walk)
        out
    }

    /** Each configuration's home in [CONFIGURATION_LAYOUT]: the names of the categories above its first place, root first. */
    private val HOME_PATHS: Map<Setting, List<String>> by lazy {
        val out = LinkedHashMap<Setting, List<String>>()
        fun walk(n: LayoutNode, above: List<String>) {
            val path = above + n.label
            for (item in n.items) if (item is Setting) { if (item !in out) out[item] = path } else walk(item as LayoutNode, path)
        }
        CONFIGURATION_LAYOUT.forEach { walk(it, emptyList()) }
        out
    }

    /**
     * User rule 2026-11-04: **the configurations tree** the arrow beside the Search window's bar opens; rethought
     * 2026-11-14 (*"it must be easy with a very intuitive navigation"*) and 2026-11-16 (*"The search of a search
     * configuration from the down arrow must be a very intuitive and easy tree navigation"*, with a sketch). From the root:
     *
     * 1. **"Recent"** — "Here": what was changed in this window, the last first; then every configuration, the last
     *    changed first ([Config.settingsChangedAt]). Each says its way to its own category ([ConfigurationLeaf.pathed]).
     * 2. **"Currently on"** — what is on now ([activeSettings]); none while nothing is.
     * 3. **"Relevant here"** — what the window is about whatever it holds ([relevant], on or off); none where nothing is.
     * 4. **"Default for this"** — what is on by default in this window ([contextSettings] of what it was opened on), and
     *    in each group the part of it in that group (user rule 2026-11-16: *"if somewhere in the app the search bar by
     *    default matches case, then in down arrow > search > matching > default for this, the user can find match case"*).
     * 5. **The categories of [CONFIGURATION_LAYOUT]** (user rule 2026-11-28, the tree the user gave): "Find by text",
     *    "Which elements", "Order", "Display", "Tasks & targets", "Calendar", "Alarms, timers & alerts", "App & history",
     *    each category ending with its own "Default for this" where some of it is on by default.
     * 6. On another page than the Task Scheduler, **that page's own category**, out of "Other pages".
     * 7. **"Other pages"** — the other feature pages, their types under them.
     * 8. **The flat list**, after all the other rows (user rule 2026-11-14: *"It allowed me to directly get the search
     *    configuration I want by typing its name in the first pop-up"*): every category below the root, named by its
     *    path (user rule 2026-11-16: *"including those that just redirect to children search configurations"*), then every
     *    configuration with its path, what is kept before how it is laid out.
     *
     * [relevant]: user rule 2026-11-14 (*"this search configuration is something relevant for the left-side menu, so it
     * should be accessible intuitively in the down arrow of the left-side menu"*) — the configurations the window is
     * about whatever it holds, said by the code that draws it and never stored (the left-side menu: "Arrange by dragging").
     *
     * Every configuration stands in it ([Setting.entries]), and a category is never empty. Nothing but a search field
     * narrows it — never the types the window searches (anomaly 2026-11-11).
     */
    fun configurationTree(
        config: Config,
        opened: Config? = null,
        relevant: List<Setting> = emptyList(),
        /** What the other ▾ trees changed and looked into ([Elsewhere]): "Recent › Elsewhere". */
        elsewhere: Elsewhere = Elsewhere(),
        /** User 2026-12-18: the tree as the account reshaped it ([configurationShapeOf]); the code's tree by default. */
        shape: ConfigurationShape = ConfigurationShape.NONE,
    ): List<ConfigurationNode> {
        fun qualified(settings: List<Setting>) = settings.map { ConfigurationLeaf(it, qualified = true) }
        // Where each configuration stands first in the tree as the user reshaped it; null: the code's tree ([homePathOf]).
        var homes: Map<Setting, List<String>>? = null
        fun pathed(settings: List<Setting>) = settings.map { s -> ConfigurationLeaf(s, pathed = true, at = homes?.let { it[s].orEmpty() }) }
        // What this window holds by default: what it was opened on, else what its page's Search button opens.
        val defaultList = contextSettings(opened ?: pageDefaultConfig(config.page))
        val defaults = defaultList.toSet()
        // A category's "Default for this": what of [defaults] stands in it, under [id]; none where nothing does.
        fun defaultsOf(id: String, settings: List<Setting>) =
            settings.filter { it in defaults }.takeIf { it.isNotEmpty() }?.let { ConfigurationCategory("$id/default", DEFAULT_NODE_LABEL, qualified(it)) }
        val changedHere = Setting.entries.filter { it in config.settingsChangedAt }.sortedByDescending { config.settingsChangedAt.getValue(it) }
        // User rule 2026-11-28: the categories as the layout gives them; two configurations of one category that read the
        // same say their type.
        // User 2026-12-18: what the user linked under a category stands in it after the code's children it kept ([shape]):
        // a configuration, or a category of the layout — never one it already stands under.
        fun linkedItem(key: String): Any? {
            val id = key.removePrefix(Kind.SearchConfiguration.name + "/").takeIf { it != key } ?: return null
            Setting.entries.firstOrNull { it.name == id }?.let { return it }
            return id.takeIf { it.startsWith(CONFIGURATION_NODE_PREFIX) }?.let { LAYOUT_BY_ID[it.removePrefix(CONFIGURATION_NODE_PREFIX)] }
        }
        fun itemsUnder(parentKey: String, own: List<Any>, above: Set<String>): List<Any> =
            (own.filter { shape.keeps(parentKey, layoutItemKey(it)) } + shape.linkedUnder(parentKey).mapNotNull(::linkedItem))
                .filter { it !is LayoutNode || it.id !in above }
                .distinctBy(::layoutItemKey)
        fun leavesOf(nodes: List<ConfigurationNode>): List<Setting> =
            nodes.flatMap { if (it is ConfigurationLeaf) listOf(it.setting) else if (it is ConfigurationCategory && it.label != DEFAULT_NODE_LABEL) leavesOf(it.children) else emptyList() }.distinct()
        fun built(n: LayoutNode, above: Set<String> = emptySet()): ConfigurationCategory {
            val items = itemsUnder(configurationNodeKey(n.id), n.items, above + n.id)
            val children = items.map { if (it is Setting) ConfigurationLeaf(it) else built(it as LayoutNode, above + n.id) }
            val twice = children.filterIsInstance<ConfigurationLeaf>().groupBy { it.label }.filterValues { it.size > 1 }.keys
            val named = children.map { if (it is ConfigurationLeaf && it.label in twice) it.copy(qualified = true) else it }
            return ConfigurationCategory(n.id, n.label, named + listOfNotNull(defaultsOf(n.id, leavesOf(children))))
        }
        // User 2026-12-18: a configuration the user moved says its new way ([ConfigurationLeaf.at]): its first place in the
        // reshaped layout, read as [HOME_PATHS] reads the code's.
        if (shape !== ConfigurationShape.NONE) {
            val out = HashMap<Setting, List<String>>()
            fun walk(parentKey: String, own: List<Any>, path: List<String>, above: Set<String>) {
                for (item in itemsUnder(parentKey, own, above)) {
                    if (item is Setting) { if (item !in out) out[item] = path }
                    else (item as LayoutNode).let { n -> walk(configurationNodeKey(n.id), n.items, path + n.label, above + n.id) }
                }
            }
            walk(CONFIGURATION_ROOT_KEY, CONFIGURATION_LAYOUT, emptyList(), emptySet())
            homes = out
        }
        val on = activeSettings(config).takeIf { it.isNotEmpty() }?.let { ConfigurationCategory(ON_NODE, "Currently on", pathed(it)) }
        val about = relevant.distinct().takeIf { it.isNotEmpty() }?.let { ConfigurationCategory("context", RELEVANT_NODE_LABEL, pathed(it)) }
        val byDefault = defaultList.takeIf { it.isNotEmpty() }?.let { ConfigurationCategory("default", DEFAULT_NODE_LABEL, pathed(it)) }
        // The window's own page, if it is another than the Task Scheduler, stands at the root, out of "Other pages".
        val ownPage = "page/" + config.page
        val tops = itemsUnder(CONFIGURATION_ROOT_KEY, CONFIGURATION_LAYOUT, emptySet())
        val layout = tops.filterIsInstance<LayoutNode>().flatMap { top ->
            if (top.id != OTHER_PAGES_NODE) return@flatMap listOf(top)
            val own = top.items.filterIsInstance<LayoutNode>().filter { it.id == ownPage }
            val rest = top.items.filterNot { it is LayoutNode && it.id == ownPage }
            own + listOfNotNull(LayoutNode(top.id, top.label, top.description, rest).takeIf { rest.isNotEmpty() })
        }
        // A configuration the user put at the root stands there as itself (no flat entry: [isFlatEntry]).
        val structure: List<ConfigurationNode> =
            layout.map { bounded(built(it), ranked = false) } + tops.filterIsInstance<Setting>().map { ConfigurationLeaf(it) }
        // Every category, by its path, as it stands away from its place: what only leads to other configurations is
        // found by its name too, in the root's flat list (those below the root) and in "Recent › Elsewhere".
        fun nested(nodes: List<ConfigurationNode>, above: List<String>): List<Pair<Boolean, ConfigurationCategory>> =
            nodes.filterIsInstance<ConfigurationCategory>().filterNot { it.label == DEFAULT_NODE_LABEL }.flatMap { node ->
                val path = above + node.label
                listOf((above.isEmpty()) to node.copy(id = FLAT_NODE_PREFIX + node.id, label = path.joinToString(TREE_PATH_SEPARATOR))) +
                    nested(node.children, path)
            }
        // A category the user linked under a second one is one category: listed once ([shape]).
        val away = nested(structure, emptyList()).distinctBy { it.second.id }
        val awayById = away.associate { (_, node) -> node.id.removePrefix(FLAT_NODE_PREFIX) to node }
        // User rule 2026-11-16: "Recent › Here" (this window), "› Elsewhere" (the other ▾ trees: what they changed, what
        // they looked into, then both, the last first), then every configuration, the last changed anywhere first.
        val changedElsewhere = Setting.entries.filter { it in elsewhere.changed }.sortedByDescending { elsewhere.changed.getValue(it) }
        val looked = elsewhere.looked.filterKeys { it in awayById }.entries.sortedByDescending { it.value }
        val elsewhereNode = if (changedElsewhere.isEmpty() && looked.isEmpty()) null else ConfigurationCategory(
            "$RECENT_NODE/elsewhere", "Elsewhere",
            listOfNotNull(
                changedElsewhere.takeIf { it.isNotEmpty() }?.let { ConfigurationCategory("$RECENT_NODE/elsewhere/changed", "Changed state recently", pathed(it)) },
                looked.takeIf { it.isNotEmpty() }?.let { l -> ConfigurationCategory("$RECENT_NODE/elsewhere/looked", "Looked into the children", l.map { awayById.getValue(it.key) }) },
            ) + (changedElsewhere.map { it to elsewhere.changed.getValue(it) } + looked.map { it.key to it.value })
                .sortedByDescending { it.second }
                .map { (what, _) -> if (what is Setting) ConfigurationLeaf(what, pathed = true) else awayById.getValue(what as String) },
        )
        fun lastChanged(setting: Setting) = maxOf(config.settingsChangedAt[setting] ?: Long.MIN_VALUE, elsewhere.changed[setting] ?: Long.MIN_VALUE)
        // User rule 2026-11-27: "Recent" held every configuration side by side (113 rows): the last changed ones by
        // rank, in parts of fifteen at most ([bounded]).
        val recent = bounded(
            ConfigurationCategory(
                RECENT_NODE, "Recent",
                listOfNotNull(
                    changedHere.takeIf { it.isNotEmpty() }?.let { ConfigurationCategory("$RECENT_NODE/here", "Here", pathed(it)) },
                    elsewhereNode,
                    ConfigurationCategory("$RECENT_NODE/all", "Every configuration, last changed first", pathed(Setting.entries.sortedByDescending(::lastChanged))),
                ),
            ),
            ranked = true,
        )
        val unranked = listOfNotNull(on, about, byDefault).map { bounded(it, ranked = false) }
        return listOf(recent) + unranked + structure + away.filterNot { it.first }.map { it.second } +
            pathed(Setting.entries.sortedBy { it.sorts })
    }

    /**
     * What the ▾ lists with "Tree to navigate" off ([Config.navigationTree]): every configuration flat, each with the way
     * to its place, what is kept before how it is laid out — the tree's own flat list.
     */
    fun flatConfigurationList(): List<ConfigurationNode> = Setting.entries.sortedBy { it.sorts }.map { ConfigurationLeaf(it, pathed = true) }

    /**
     * User rule 2026-11-27 (*"Make sure there are not lots of elements in one node of the tree structure, or the user will
     * take time to find the right branch"*): **the most rows a category of the ▾ tree holds** — the root's flat list alone
     * excepted, which is there to be typed into (user rule 2026-11-14). `NavigationTreeTest` reads every node.
     */
    const val MAX_TREE_NODE_ROWS: Int = 15

    /**
     * [node] with no category holding more than [MAX_TREE_NODE_ROWS] rows: one that does has its rows cut, in their
     * order, into consecutive parts, each a category of its own — named by its ranks where the order is the point
     * ([ranked]: "Recent", "1–15"), else by its first and last rows ("Alarm – Sort by"); parts of parts where they are
     * many. What a node's own builder can group by meaning (the families, "Sorting") it groups first: this is the net
     * under every node.
     */
    fun bounded(node: ConfigurationCategory, ranked: Boolean): ConfigurationCategory {
        fun nameOf(n: ConfigurationNode) = if (n is ConfigurationLeaf) n.name else n.label
        fun split(id: String, rows: List<ConfigurationNode>, firstRank: Int): List<ConfigurationNode> {
            if (rows.size <= MAX_TREE_NODE_ROWS) return rows
            // The size of each part: the least power of the bound that leaves no more parts than the bound.
            var size = MAX_TREE_NODE_ROWS
            while ((rows.size + size - 1) / size > MAX_TREE_NODE_ROWS) size *= MAX_TREE_NODE_ROWS
            return rows.chunked(size).mapIndexed { i, part ->
                val from = firstRank + i * size
                val label = if (ranked) "$from–${from + part.size - 1}" else "${nameOf(part.first())} – ${nameOf(part.last())}"
                ConfigurationCategory("$id/part$from", label, split("$id/part$from", part, from))
            }
        }
        val children = node.children.map { if (it is ConfigurationCategory) bounded(it, ranked) else it }
        return node.copy(children = split(node.id, children, 1))
    }

    /**
     * User rule 2026-11-16 (*"If I did this recently from another down arrow, it will appear in arrow > recent >
     * elsewhere"*): **what the other ▾ trees did** — the configurations their windows changed and when ([changed], the
     * last time any did), and the categories they looked into ([looked], by node id). Local to the device; never stored
     * in a window's configuration.
     */
    data class Elsewhere(val changed: Map<Setting, Long> = emptyMap(), val looked: Map<String, Long> = emptyMap()) {
        companion object {
            /** What the windows [others] changed: each configuration at the last time one of them did. */
            fun changedIn(others: List<Config>): Map<Setting, Long> {
                val out = HashMap<Setting, Long>()
                for (config in others) for ((setting, at) in config.settingsChangedAt) if (at > (out[setting] ?: Long.MIN_VALUE)) out[setting] = at
                return out
            }
        }
    }

    /**
     * Whether looking into the node [id] is worth remembering for "Looked into the children" ([Elsewhere.looked]): a
     * category of the tree's structure, not one that only lists configurations found elsewhere ("Recent", "Currently
     * on", "Relevant here", a "Default for this").
     */
    fun isLookedIntoWorthy(id: String): Boolean {
        val own = id.removePrefix(FLAT_NODE_PREFIX)
        return !(own == RECENT_NODE || own.startsWith("$RECENT_NODE/") || own == ON_NODE || own == "context" || own == "default" || own.endsWith("/default"))
    }

    /**
     * The categories above [setting]'s own place in the tree, root first ([ConfigurationLeaf.path]): its first place in
     * [CONFIGURATION_LAYOUT]; none for Reset, a row of the root alone.
     */
    fun homePathOf(setting: Setting): List<String> = HOME_PATHS[setting].orEmpty()

    /**
     * User rule 2026-11-16 (the sketch: *"where to search: id, name, description, buttons, children"*): what a
     * configuration is called in the tree, where its category says the rest — "Where to search › Id"; elsewhere (the
     * Configuration Search window, a row of the search over configurations) its whole [Setting.label].
     */
    fun treeLabelOf(setting: Setting): String =
        when (setting) {
            Setting.SearchInId, Setting.ChildSearchInId -> "Id"
            Setting.SearchInName, Setting.ChildSearchInName -> "Name"
            Setting.SearchInDescription, Setting.ChildSearchInDescription -> "Description"
            Setting.SearchInButtons, Setting.ChildSearchInButtons -> "Buttons"
            Setting.SearchInFacts, Setting.ChildSearchInFacts -> "Facts"
            Setting.SearchInChildren -> "Search the children"
            Setting.ChildDistance -> "Parent distance"
            // The tree's narrow column: with its switch, the whole name took two lines.
            Setting.NotIncludedInOthers -> "Not in others"
            else -> setting.label
        }

    /** The id of the tree's first node ([configurationTree]). */
    const val RECENT_NODE: String = "recent"

    /** The id of "Currently on" ([configurationTree]). */
    const val ON_NODE: String = "on"

    /** What a category of the root's flat list wears before its own id ([configurationTree]): it is that category again. */
    const val FLAT_NODE_PREFIX: String = "all:"

    /** The node of what is on by default here, at the root and in each group ([configurationTree]). */
    const val DEFAULT_NODE_LABEL: String = "Default for this"

    /**
     * The tree's "Relevant here" ([configurationTree]): what the window is about (its `relevant`), on or off. "On for
     * this list" until 2026-11-14; until 2026-11-16 it held what the window was opened on and what is on now too, which
     * "Default for this" and "Currently on" hold since.
     */
    const val RELEVANT_NODE_LABEL: String = "Relevant here"

    /** The id of the node holding the pages the window is not on ([configurationTree]). */
    const val OTHER_PAGES_NODE: String = "other-pages"

    /** What the id of the pop-up of "General" held in a window's [Config.inside]: a node the tree no longer has (2026-11-14). */
    private const val RETIRED_GENERAL_POPUP: String = "▾/general"

    /**
     * User rule 2026-11-16 (*"the description of a search configuration is displayed in an info bubble when hovering over
     * it"*): **the description of the [Kind.SearchConfiguration] row [id]** — a configuration's ([settingDescription]) or a
     * node's of the tree ([nodeDescription]); what "Where to search › Description" reads. Null for an id that is neither.
     */
    fun configurationDescription(id: String): String? =
        if (id.startsWith(CONFIGURATION_NODE_PREFIX)) nodeDescription(id.removePrefix(CONFIGURATION_NODE_PREFIX).removePrefix(FLAT_NODE_PREFIX))
        else Setting.entries.firstOrNull { it.name == id }?.let(::settingDescription)

    /** What [setting] does, in a sentence or two: its info bubble ([configurationDescription]). */
    /** What the methods every list offers mean (anomaly 2026-11-20: "relevance" was read as nothing). */
    private const val SORT_KEY_HINTS: String =
        "Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing " +
            "typed, the list's own order. Name: alphabetical."

    private const val EVOLUTION_INVOLVEMENT_HINT: String =
        "Involvement: the evolutions given to the tasks of \"Involvement of\" first, then those relative to one of them, then the rest."

    fun settingDescription(setting: Setting): String =
        when (setting) {
            Setting.SearchText -> "What the window's bar holds: the rows that answer it are listed, the best answers first."
            Setting.MatchCase -> "The bars match only text written with the same capitals."
            Setting.WholeWord -> "The bars match only whole words, never part of a longer word."
            Setting.Regex -> "The bars hold regular expressions."
            Setting.SearchInId -> "The bars are matched against each row's id."
            Setting.SearchInName -> "The bars are matched against each row's name — the only part searched by default."
            Setting.SearchInDescription -> "The bars are matched against each row's description, the text of its info bubble."
            Setting.SearchInButtons -> "The bars are matched against the labels of what can be pressed on each row."
            Setting.SearchInFacts ->
                "The bars are matched against each fact of a row, one \"label: value\" line each, as its deep copy writes them " +
                    "(a history unit's \"Device: …\", \"Changed configuration: …\", \"Time: 2026-10-04 13:20\")."
            Setting.SearchInChildren -> "A row is also found by its children: those at the parent distance below, by the parts checked here."
            Setting.ChildSearchInId -> "A row is found by its children's ids."
            Setting.ChildDistance -> "How far below a row its children are read: any, every level; 1, its direct children; 2, their children alone…"
            Setting.ChildSearchInName -> "A row is found by its children's names."
            Setting.ChildSearchInDescription -> "A row is found by its children's descriptions."
            Setting.ChildSearchInButtons -> "A row is found by the labels of what can be pressed on its children."
            Setting.ChildSearchInFacts -> "A row is found by its children's facts."
            Setting.SearchBars -> "More bars beside the window's own, and the formula that puts them together (AND, OR, NOT)."
            Setting.Types -> "The types of element the window lists."
            Setting.PageTypes -> "The type selector offers only the types of the window's feature page."
            Setting.ResetSearch -> "Puts the window back to the configuration it opened with."
            Setting.CompletionList -> "What the bar offers to complete what is typed."
            Setting.SortResults ->
                "The order of every row: the sorting methods checked, the first one dominant. " + SORT_KEY_HINTS
            Setting.CalendarAdd -> "Only what can be put on the calendar at the instant given."
            Setting.CalendarAt -> "Only what is on the calendar at the instant given."
            Setting.DatedOnDays ->
                "Only the rows dated on one of the days of the week checked: a history unit, a notification, a log entry, or any other element at its creation. " +
                    "A span of days: \"Dated from\". When a box was checked: \"Checked on\"."
            Setting.DatedFrom ->
                "Only the rows dated from this instant on: a history unit, a notification, a log entry, or any other element at its creation. Its drop-down fills it and " +
                    "\"Dated until\" with a span: today, yesterday, the last 7 or 30 days."
            Setting.DatedUntil -> "Only the rows dated until this instant: a history unit, a notification, a log entry, or any other element at its creation."
            Setting.CheckedOnDays -> "Only the rows with a check box checked on one of the days checked: a type, a notification source, any box of a list."
            Setting.RowsListed ->
                "Only the contexts whose list holds from this many rows to that many, were it opened now: the context's own list, or " +
                    "the list its down arrow (▾) opens from. A ▾'s context is a child of the context of the list it opens from."
            Setting.ArrowCategory ->
                "Only the contexts whose down arrow (▾) is given one of the categories checked: the lists whose ▾ is of that category."
            Setting.RowText -> "A text drawn at the left of one row of the list: the row's place (1, the first) and the text."
            Setting.LettersAt ->
                "Only the rows whose text has the letters typed in the numbered boxes at those places: box 1, the first letter (starts with); " +
                    "box 5, the fifth. Upper or lower case alike. The text: the row's name, its id, or for a context the title of row 1, 2, 3... of the list it shows."
            Setting.ExcludedElements -> "Elements always kept out of the list."
            Setting.IncludedElements -> "Elements always in the list, whatever else narrows it."
            Setting.AddedIn ->
                "Only the elements added in the window chosen, in its added elements list: \"this window\" is the one the list stands in. " +
                    "\"Any window\" reads every window's, or only those of the windows checked: open or not, with a tab in the window bar " +
                    "or none (a pop-up), their added elements shown or hidden. " +
                    "Sort by \"when added to the window\" lists them in the order they were added."
            Setting.ActionsOf ->
                "Only the actions on the elements added in the window chosen, grouped by the elements they act on: \"this window\" " +
                    "is the one the list stands in. What an actions section lists."
            Setting.MenuOf ->
                "Only the items of the left-side menu of the page chosen, in the menu's order: \"this page\" is the one the window " +
                    "stands on. What the left-side menu lists."
            Setting.OptionsOf ->
                "Only the entries the field that opened the window gives it: a drop-down's, a right-click menu's, a list of " +
                    "integers'. The rest of the configuration narrows them. What every such list opens with."
            Setting.Pickable ->
                "Only the tasks the field that opened the window can take: a cell's task, a parent that makes no cycle, " +
                    "a task an evolution is relative to. Off, every task is listed, and a pick the field cannot take does nothing."
            Setting.PinnedRows ->
                "The rows always at the top of the list, in this order: the search bar's row, the left-side menu's page selector. " +
                    "Row 1 is the first of them. Each filter starts at the row after them, unless its own \"from row\" says otherwise."
            Setting.PinWhen ->
                "An action row pinned in the actions section while the added elements are as many as said, every one of the " +
                    "type said: opened, the list scrolled to it. Unpinned once they no longer are. The first rule that holds wins. " +
                    "By default, one md element alone pins its \"Text\"."
            Setting.BarInEditMode ->
                "When the window appears, the caret is in its search bar: type at once. Off, click the bar to type in it."
            Setting.CheckBoxes ->
                "A check box at the left of each row, checked while the row is one of the window's added elements: check it to add the row, uncheck it to take it out."
            Setting.NotIncludedInOthers ->
                "Only the intervals of an element that no other interval of the same element includes — where it stands on the timeline, each stretch once — and their bounds. Off, every sub-interval too: a list with no end."
            Setting.HasCategory -> "Yes: only the elements carrying a category, of any type. No: only those with none."
            Setting.AddedListMode ->
                "The rows are a window's added elements: a row's menu removes it from the window's list, keeps it alone or shows its actions alone, where another list's adds it."
            Setting.ClickAdds ->
                "A click on a row adds it to the added elements, a second click takes it out: the rows clicked one after " +
                    "another all stay. Shift+click adds the rows between. Off: a click selects the row alone."
            Setting.NoParentOfKinds -> "Only the elements with no parent of the types checked."
            Setting.ParentsOf -> "Only the parents of the elements given."
            Setting.ChildrenOf -> "Only the direct children of the elements given: the subtasks of a task, the tasks of a category..."
            Setting.ChangedFrom ->
                "Only the elements a history unit changed from this instant on. Its drop-down fills it and \"Changed until\" with a " +
                    "span: today, yesterday, the last 7 or 30 days. The day something else happened: list its history first."
            Setting.ChangedUntil -> "Only the elements a history unit changed until this instant."
            Setting.InvolvementOf -> "The tasks the order involvement puts first: the evolutions given to them, then those relative to them, then the rest."
            Setting.ParentDistance -> "How far above those elements a parent stands to be listed: 1, the direct parents; 2, their parents alone…"
            Setting.GroupByAddedElements -> "The actions grouped by the added elements they act on."
            Setting.ExpandResults -> "The top rows open, showing their children, from the start."
            Setting.ShowExpandedChildren -> "A row's expansion button shows its children under it, in the same list, shifted to the right: its sub-tree, its linked " +
                    "children, or what is under it in the category DAG. Off: a row shows nothing under it."
            Setting.NavigationTree ->
                "The rows laid out as a tree to navigate: recent, on, default, by group and by type, no node holding more " +
                    "than $MAX_TREE_NODE_ROWS rows, then every row flat to find it by its name. In a list of elements: the task " +
                    "trees, then a node per type, while the bar is empty. Off: every row flat."
            Setting.CategoryTree ->
                "The tree is the minimum-node category DAG, calculated again each time what it is made of changes: a category opens on what is in it and " +
                    "on the categories under it. Each element is there once, in all the categories above it, with as few category " +
                    "rows as possible, so a category may stand at several places. While the bar holds text, every row flat."
            Setting.CategoryOrder ->
                "In \"Minimum-node category DAG\", the categories one under the other in this order: the shape, then the color, then the " +
                    "size. Those not in it, and every one while it is empty, are where the app puts them to have as few category rows as possible."
            Setting.ChildrenInDag ->
                "Only what is under the row whose arrow opened this window, in the DAG the rows are laid out as now. Off: every row of that DAG."
            Setting.ExpandInPopup -> "A row's arrow shows what is under it in a pop-up window. Off: under the row, shifted to the right."
            Setting.SearchSortsOnly -> "The actions section's bar sorts the actions and hides none."
            Setting.MenuCustomizing -> "A press selects a row and activates nothing; a held press drags the selected rows into the order kept."
            Setting.DropButtons -> "A button on every element to drop it from the list."
            Setting.Entries ->
                "The entries the menu lists, by name, in this order: one the menu has and this does not name is not listed. " +
                    "Empty: every entry the menu has, in its own order."
            Setting.UserDragOnCalendarOption ->
                "In the list of what a press on the calendar could drag: each row has a check box, checking what follows the " +
                    "pointer at the next press on the calendar, and an arrow whose pop-up says more (only a part of the interval, " +
                    "sticking to the bounds nearby)."
            Setting.RightClickChecksAlone ->
                "In a list with check boxes, a right-click on a row checks it and unchecks every other one; " +
                    "Shift + right-click opens the row's menu. Off: the right-click opens the menu, whose \"check only this\" does it."
            Setting.Size ->
                "The size a window opens at, in dp, each side at most a share of the room the app gives it: the room's own size " +
                    "where it is smaller. A window resized keeps its own size on this device; its head's \"Use this size as the " +
                    "default here\" writes it here."
            Setting.Separators ->
                "A horizontal line between groups of rows: in a background menu, between the window's own options and those of " +
                    "the section right-clicked (its actions or its added elements)."
            Setting.RowLayout ->
                "What a row shows, in this order, whatever its type: each row draws the parts it has (an alarm has no path). " +
                    "Default: the row as the list draws it. Set, a title in it is shown whole and the task rows scroll sideways " +
                    "(Shift + wheel, or the bar under it) where one is wider than the list."
            Setting.ButtonFollowsExpansion ->
                "On: the left-side menu button that opened this window saves which rows are open (sub-tree rows included) each " +
                    "time one is opened or closed, and opens this window with them next time. Off: the button keeps the open " +
                    "rows it last saved; its right-click \"Update\" saves them, with the rest of the window."
            // Anomaly 2026-11-19 (*"Add description bubble info for all the search configuration elements as well"*): each
            // type's filter says what it keeps; it read "Keeps the tasks by 'In a task tree'", its own name again.
            Setting.TaskInTree -> "Yes: only the tasks a task tree holds. No: only the tasks deleted from every tree, kept for what was done."
            Setting.TaskTreeRoot -> "Yes: only the tasks at the root of a task tree, directly under \"Task trees\". No: every other task."
            Setting.TaskSchedulable -> "Yes: only the tasks the scheduler can place — a task with no sub-task, still in a tree. No: the others."
            Setting.TaskCategory -> "Only the tasks carrying the category chosen."

            Setting.TaskOnCalendar -> "Yes: only the tasks with at least one block on the calendar. No: the tasks with none."
            Setting.TaskBoxesFrom -> "Only the tasks with a block on the calendar still running at this instant (with \"until\", one block doing both)."
            Setting.TaskBoxesUntil -> "Only the tasks with a block on the calendar starting by this instant (with \"from\", one block doing both)."
            Setting.CategoryHasRules -> "Yes: only the categories with at least one rule. No: those with none."
            Setting.PeriodOriginSetting -> "Yes: only the periods the app comes with. No: only the periods you made."
            Setting.PeriodDrawingSetting -> "Only the periods drawn on the calendar the way chosen."
            Setting.PeriodResilienceSetting -> "Only the periods the task chosen has this much resilience to: none (it may not run there), some, or all."
            Setting.PeriodOnCalendar -> "Yes: only the periods with at least one block on the calendar. No: those with none."
            Setting.PeriodBoxesFrom -> "Only the periods with a block on the calendar still running at this instant."
            Setting.PeriodBoxesUntil -> "Only the periods with a block on the calendar starting by this instant."
            Setting.AlarmStateSetting -> "Only the alarms that are on, or only those that are off."
            Setting.AlarmDays -> "Only the alarms that ring on at least one of the days checked."
            Setting.TimerStateSetting -> "Only the timers that are idle, running or paused, as chosen."
            Setting.ChronoStateSetting -> "Only the chronos that are idle, running or paused, as chosen."
            Setting.QuotaRepeatsSetting -> "Yes: only the quotas whose loop repeats. No: only those that run once."
            Setting.ReminderRepeatsSetting -> "Only the one-off reminders, or only the repeating ones."
            Setting.BlockElements -> "Only the calendar blocks of the elements chosen."
            Setting.HistoryCategorySetting ->
                "Only the history units of one undo list: edits, selections, the calendar, the main one, the moves of the focus between windows. " +
                    "A window opened or closed: \"What was done to a window\"."
            Setting.HistoryWindowSetting -> "Only the history units made in the window chosen, or by the scheduler engine."
            Setting.HistoryUndoneSetting -> "Yes: only the history units undone on their device (still redoable there). No: those not undone."
            Setting.HistoryChangedKindsSetting -> "Only the history units that changed an element of one of the types checked."
            Setting.HistoryChangedElementSetting -> "Only the history units that changed the element chosen, even one deleted since."
            Setting.HistoryWindowChangeSetting ->
                "Only the history units that did what is checked to a window: opened it, closed it, minimized it, brought it back, moved it…"
            Setting.NotificationSourceSetting -> "Only the notifications that came from what is checked: a task to do now, an eye break, an alarm…"
            Setting.RelationSectionSetting -> "Only the task relations of one section of the task relations list."
            Setting.ShortcutReboundSetting -> "Yes: only the keyboard shortcuts bound to another chord than the one they come with. No: the others."
            Setting.WindowStatusSetting -> "Only the windows that are open, minimized to the window bar, or not open."
            Setting.WindowDeviceSetting -> "Only the windows of this device, or only those the account's other devices have open."
            Setting.WindowDuplicatesSetting -> "Hidden: one row per type of window rather than one per window."
            Setting.WindowListedKindsSetting -> "Only the windows whose search configuration lists one of the types checked."
            Setting.HistoryMadeInWindowSetting ->
                "Only the history units made in this one window — by its id, an open window or a closed one."
            Setting.PromptProject, Setting.AnswerProject, Setting.ReasoningProject ->
                "Only the Claude Code log entries of the project chosen."
            Setting.PromptFrom, Setting.AnswerFrom, Setting.ReasoningFrom -> "Only the Claude Code log entries written from this instant on."
            Setting.PromptUntil, Setting.AnswerUntil, Setting.ReasoningUntil -> "Only the Claude Code log entries written until this instant."
            else -> {
                val kind = setting.section
                when {
                    kind == null -> setting.label + "."
                    setting.sorts -> "The order of the ${kind.plural}: the sorting methods checked, the first one dominant. " +
                        SORT_KEY_HINTS + (if (kind == Kind.PresenceEvolution || kind == Kind.MinimumEvolution) " " + EVOLUTION_INVOLVEMENT_HINT else "")
                    else -> "Keeps the ${kind.plural} by \"${setting.label}\". " + (filterHint(listOf(setting)) ?: "")
                }.trim()
            }
        }

    /** What the node [id] of the configurations tree holds: its info bubble ([configurationDescription]). */
    fun nodeDescription(id: String): String? {
        if (id.endsWith("/default") || id == "default") return "The configurations on by default in this window" +
            (if (id == "default") "." else ", among those of this category.")
        // User rule 2026-11-28: a category of the layout says what it holds ([CONFIGURATION_LAYOUT]).
        LAYOUT_BY_ID[id]?.description?.let { return it }
        // User rule 2026-11-27: the parts a long category is cut into ([bounded]).
        if ("/part" in id) return "Part of a category too long to read at a glance: its rows in their order, from the first named to the last."
        if (id == "$RECENT_NODE/all") return "Every configuration, the last changed here or in another ▾ tree first."
        if (id.startsWith("kind/")) {
            val kind = Kind.entries.firstOrNull { it.name == id.removePrefix("kind/") } ?: return null
            return (if (kind == Kind.Category) "A category is a label and nothing else. Any element can be in a category list: take one of these where you need no more than the label.\n" else "") +
                "The configurations of the ${kind.plural}: their filters, then their order."
        }
        if (id.startsWith("page/")) {
            val page = FEATURE_PAGES.firstOrNull { it.id == id.removePrefix("page/") } ?: return null
            return "The types of the ${page.label} page, each with its configurations."
        }
        return when (id) {
            RECENT_NODE -> "Every configuration, the last changed first; \"Here\" holds those changed in this window."
            "$RECENT_NODE/here" -> "The configurations changed in this window, the last first."
            "$RECENT_NODE/elsewhere" -> "The configurations changed, and the categories looked into, from other ▾ trees."
            "$RECENT_NODE/elsewhere/changed" -> "The configurations changed from other ▾ trees, the last first."
            "$RECENT_NODE/elsewhere/looked" -> "The categories looked into from other ▾ trees, the last first."
            ON_NODE -> "The configurations set otherwise than \"any\" in this window."
            ROOT_NODE -> "The configurations tree itself: the down arrow lists its children, as a category's arrow lists that category's."
            "context" -> "What this window is about, on or off."
            OTHER_PAGES_NODE -> "The feature pages other than this window's, each with its types."
            else -> null
        }
    }

    /** What the id of a node of the configurations tree wears as a [Kind.SearchConfiguration] row; a leaf's is its [Setting]'s name. */
    const val CONFIGURATION_NODE_PREFIX: String = "node:"

    /**
     * Every node of the configurations tree that has children ([SettingRole.Group]), top down: those of a window opened
     * on nothing, on each page in turn — a page's own node stands in the tree of the windows of the other pages.
     */
    fun configurationCategories(): List<ConfigurationCategory> = CONFIGURATION_CATEGORIES

    private val CONFIGURATION_CATEGORIES: List<ConfigurationCategory> by lazy {
        fun walk(nodes: List<ConfigurationNode>): List<ConfigurationCategory> =
            // A category of the root's flat list is one found elsewhere: no row of its own.
            nodes.filterIsInstance<ConfigurationCategory>().filterNot { it.id.startsWith(FLAT_NODE_PREFIX) }.flatMap { listOf(it) + walk(it.children) }
        // User 2026-12-18: the root is an element too — what the ▾'s "Children of" names by default.
        val root = ConfigurationCategory(ROOT_NODE, ROOT_NODE_LABEL, configurationTree(Config()).filterNot(::isFlatEntry))
        listOf(root) + FEATURE_PAGES.flatMap { walk(configurationTree(Config(page = it.id))) }.distinctBy { it.id }
    }

    /** The search configuration children of the [Kind.SearchConfiguration] row [id], by id: a node's, in the tree's order; a leaf has none. */
    fun configurationChildIds(id: String): List<String> {
        // User request 2026-11-27: a check-box configuration's children are its check boxes ([checkBoxOptionRows]).
        Setting.entries.firstOrNull { it.name == id }?.let { setting ->
            return CHECK_BOX_OPTIONS[setting].orEmpty().map { checkBoxRowId(setting, it) }
        }
        if (!id.startsWith(CONFIGURATION_NODE_PREFIX)) return emptyList()
        // A category of the root's flat list is that category again.
        val own = id.removePrefix(CONFIGURATION_NODE_PREFIX).removePrefix(FLAT_NODE_PREFIX)
        val node = configurationCategories().firstOrNull { it.id == own } ?: return emptyList()
        return node.children.map(::configurationRowId)
    }

    /**
     * User 2026-12-18 (docs/general/window_row.md: *"On the app, the user can get any row they want, displayed the way they want"*,
     * the configurations "have defined trees … the user can modify those trees"): **the root of the configurations tree**,
     * an element like its categories ([CONFIGURATION_ROOT_KEY]). The ▾ lists its children ([Filters.childrenOf], set by the
     * ▾ that opens it), as a category's pop-up lists that category's.
     */
    const val ROOT_NODE: String = "root"

    /** What the root of the configurations tree is called where it is named ("Children of: …"). */
    const val ROOT_NODE_LABEL: String = "Configurations tree"

    /** The key of the configurations tree's root ([ROOT_NODE]): what the ▾'s "Children of" holds by default. */
    const val CONFIGURATION_ROOT_KEY: String = "SearchConfiguration/" + CONFIGURATION_NODE_PREFIX + ROOT_NODE

    /** The element key of the category [nodeId] of the configurations tree (`SearchConfiguration/node:display`). */
    fun configurationNodeKey(nodeId: String): String = Kind.SearchConfiguration.name + "/" + CONFIGURATION_NODE_PREFIX + nodeId

    /** The element key of [setting] (`SearchConfiguration/MatchCase`). */
    fun configurationKey(setting: Setting): String = Kind.SearchConfiguration.name + "/" + setting.name

    /** The element key an item of [CONFIGURATION_LAYOUT] is: a configuration's, a category's. */
    private fun layoutItemKey(item: Any): String = if (item is Setting) configurationKey(item) else configurationNodeKey((item as LayoutNode).id)

    /**
     * The children the code gives the category [parentKey] — the root's are the top categories of [CONFIGURATION_LAYOUT];
     * null where [parentKey] is no category the user can reshape (a configuration, "Recent", "Currently on"… which say
     * what the window is, not where a configuration stands).
     */
    fun layoutChildKeys(parentKey: String): List<String>? {
        if (parentKey == CONFIGURATION_ROOT_KEY) return CONFIGURATION_LAYOUT.map(::layoutItemKey)
        val prefix = Kind.SearchConfiguration.name + "/" + CONFIGURATION_NODE_PREFIX
        if (!parentKey.startsWith(prefix)) return null
        return LAYOUT_BY_ID[parentKey.removePrefix(prefix)]?.items?.map(::layoutItemKey)
    }

    /** Whether the user can give [parentKey] children or take them off: the root and the categories of [CONFIGURATION_LAYOUT]. */
    fun isShapedConfigurationNode(parentKey: String): Boolean = layoutChildKeys(parentKey) != null

    /**
     * User 2026-12-18: **the configurations tree as the account has reshaped it** — the code's tree ([CONFIGURATION_LAYOUT])
     * with the user's [links] under its categories ([ElementLink]s, as any element is given a child) and without the
     * children the user took off ([unlinked], by [ElementTree.linkId]). The one reading of the tree's shape: the ▾ draws it
     * ([configurationTree]), and the parents and children of a configuration are it ([ElementTree]).
     */
    class ConfigurationShape(links: List<ElementLink>, val unlinked: Set<String>) {
        private val linksUnder: Map<String, List<String>> =
            links.filter { it.parent.startsWith(Kind.SearchConfiguration.name + "/") }
                .groupBy { it.parent }
                .mapValues { (_, l) -> l.sortedWith(compareBy({ it.rank }, { it.id })).map { it.child } }

        /** What the user linked under [parentKey], in its order. */
        fun linkedUnder(parentKey: String): List<String> = linksUnder[parentKey].orEmpty()

        /** Whether the code's child [childKey] still stands under [parentKey]. */
        fun keeps(parentKey: String, childKey: String): Boolean = ElementTree.linkId(parentKey, childKey) !in unlinked

        /** The code's children of [parentKey] the user did not take off ([layoutChildKeys]); null for no such category. */
        fun keptLayoutChildren(parentKey: String): List<String>? = layoutChildKeys(parentKey)?.filter { keeps(parentKey, it) }

        /** Every configuration element's parents in the code's tree the user did not take off: what [ElementTree.parentIndex] adds. */
        val layoutParents: Map<String, Set<String>> by lazy {
            val out = HashMap<String, MutableSet<String>>()
            val parents = listOf(CONFIGURATION_ROOT_KEY) + LAYOUT_BY_ID.keys.map(::configurationNodeKey)
            for (parent in parents) for (child in keptLayoutChildren(parent).orEmpty()) out.getOrPut(child, ::LinkedHashSet).add(parent)
            out
        }

        companion object {
            val NONE: ConfigurationShape = ConfigurationShape(emptyList(), emptySet())
        }
    }

    /**
     * The [ContextDefault] row keeping the code's children the user took off the configurations tree: its `added` the
     * links' ids ([ElementTree.linkId]). One small row, synced as the contexts' defaults are; never a context of its own.
     */
    const val UNLINKED_CONFIGURATIONS_ROW: String = "configurations-tree:unlinked"

    /** The code's children the user took off the configurations tree, by link id ([UNLINKED_CONFIGURATIONS_ROW]). */
    fun unlinkedConfigurations(defaults: List<ContextDefault>): Set<String> =
        defaults.firstOrNull { it.id == UNLINKED_CONFIGURATIONS_ROW }?.let { Config.decode(it.config)?.added?.toSet() }.orEmpty()

    /** [defaults] keeping [unlinked] as the configurations tree's children taken off: its row dropped once none is. */
    fun withUnlinkedConfigurations(defaults: List<ContextDefault>, unlinked: Set<String>): List<ContextDefault> {
        val rest = defaults.filterNot { it.id == UNLINKED_CONFIGURATIONS_ROW }
        return if (unlinked.isEmpty()) rest else rest + ContextDefault(UNLINKED_CONFIGURATIONS_ROW, Config(added = unlinked.sorted()).encode())
    }

    /** The configurations tree as [state] has reshaped it ([ConfigurationShape]), kept for the last lists it was read from. */
    fun configurationShapeOf(state: SchedulerState): ConfigurationShape {
        shapeMemo?.let { (links, defaults, shape) -> if (links === state.elementLinks && defaults === state.contextDefaults) return shape }
        val unlinked = unlinkedConfigurations(state.contextDefaults)
        // An account that reshaped nothing has the code's tree, as one: nothing to read twice ([ConfigurationShape.NONE]).
        val shape =
            if (unlinked.isEmpty() && state.elementLinks.none { it.parent.startsWith(Kind.SearchConfiguration.name + "/") }) ConfigurationShape.NONE
            else ConfigurationShape(state.elementLinks, unlinked)
        shapeMemo = Triple(state.elementLinks, state.contextDefaults, shape)
        return shape
    }

    @Volatile
    private var shapeMemo: Triple<List<ElementLink>, List<ContextDefault>, ConfigurationShape>? = null

    /**
     * Healed (2026-12-18): **a ▾ window's configuration stored before its rows were "Children of" its category** — it says
     * no parent and never had one set — takes the one its caller gives ([opened]). One the user cleared says so in its
     * change times ([Config.settingsChangedAt]) and stays cleared.
     */
    fun healedTreeParent(stored: Config, opened: Config): Config =
        if (opened.filters.childrenOf.isEmpty() || stored.filters.childrenOf.isNotEmpty() || Setting.ChildrenOf in stored.settingsChangedAt) stored
        else stored.copy(filters = stored.filters.copy(childrenOf = opened.filters.childrenOf))

    /** What a ▾ window under the category [parentKey] opens with: [opened], its "Children of" that category (docs/general/window_row.md: the caller defines it). */
    fun underTreeNode(opened: Config, parentKey: String): Config = opened.copy(filters = opened.filters.copy(childrenOf = setOf(parentKey)))

    /** The [Setting] an added [Kind.SearchConfiguration] row is, where it has no search configuration children; else null. */
    fun settingOf(row: Result): Setting? =
        (row as? ItemResult)?.takeIf { it.kind == Kind.SearchConfiguration }?.let { item -> Setting.entries.firstOrNull { it.name == item.id } }

    /**
     * User rule 2026-11-13: **one Search window as the "State in each window" action lists it** ([AddedAction.ConfigurationStates]):
     * its [id] — a frame id (`Search#2`), a menu button's, or a ▾ window's (its owner's id and "▾") — its [title], the
     * [config] it holds, [open] or only saved, and [set], what writes its configuration (null: shown, not changed from there).
     */
    class SearchWindowState(
        val id: String,
        val title: String,
        val config: Config,
        val open: Boolean,
        val set: ((Config) -> Unit)? = null,
        /** User request 2026-11-29: a tab of the window bar stands for it - a frame open; a pop-up, the menu, a window inside another have none. */
        val tab: Boolean = false,
        /** Its added elements section is drawn - neither retracted to its arrow nor taken off ([AddedWindowTrait]). */
        val addedShown: Boolean = true,
    )

    /**
     * User rule 2026-11-11: **the search configuration of a pop-up of the configurations tree** as it opens — the tree is
     * a search over search configurations, so its type is [Kind.SearchConfiguration] alone. Its search text is the
     * pop-up's search field; the arrow in that pop-up's bar opens the tree of THIS configuration, one level down.
     */
    /**
     * **The ▾'s own search** (user rule 2026-11-11; 2026-11-16: *"the same logic everywhere, what changes are the default
     * values"*): a Search window like any, whose defaults are the search configurations, in the tree's order
     * ([TREE_ORDER_SORTS]), its bar reading their names and their children's at any depth — so a category is found by what
     * it holds ([CHILD_DISTANCE_ANY]).
     */
    val CONFIGURATION_SEARCH: Config by lazy { contextDefault(CONFIGURATION_TREE_CONTEXT) }

    /**
     * User 2026-12-01 (*"A context element is associated to the context of apparition of a window"*): **what the ▾ of a
     * list in the context [opener] opens with** - [CONFIGURATION_SEARCH] in that ▾'s own context
     * ([ContextDomain.arrowContextId]), the configurations tree's where the catalog keeps none.
     */
    fun arrowSearchOf(opener: String?): Config {
        val id = ContextDomain.arrowContextId(opener)
        return if (id == CONFIGURATION_TREE_CONTEXT) CONFIGURATION_SEARCH else CONFIGURATION_SEARCH.copy(context = id)
    }

    /** [next], what [previous] became by a change of [settings] at [nowMillis]: their change times written ([Config.settingsChangedAt]). */
    fun withChanged(previous: Config, next: Config, settings: Collection<Setting>, nowMillis: Long): Config =
        if (next == previous) next else next.copy(settingsChangedAt = previous.settingsChangedAt + settings.associateWith { nowMillis })

    /** [Filters.parentDistance] for the highest distance there is: the list's first row, "highest parent distance (n)". */
    const val PARENT_DISTANCE_HIGHEST: Int = 0

    /** What the parent distance's field reads: the number, or the highest one there is ([highest]). */
    fun parentDistanceLabel(distance: Int, highest: Int): String =
        if (distance == PARENT_DISTANCE_HIGHEST) "highest ($highest)" else distance.toString()

    /** The parent distance a row of its list of integers ([integerResults]) sets; null for no such row. */
    fun parentDistanceOf(id: String): Int? = if (id == HIGHEST_INTEGER) PARENT_DISTANCE_HIGHEST else id.toIntOrNull()?.takeIf { it >= 1 }

    /** The stored form of a [Config] — strings, so an unknown value decodes to its default. */
    @Serializable
    private data class StoredConfig(
        val query: String = "",
        val kinds: List<String> = listOf(Kind.Task.name),
        val taskInTree: String? = null,
        /** New 2026-11-14: absent = any. */
        val taskTreeRoot: String? = null,
        /** New 2026-10-01: absent from an older build's = any. */
        val taskSchedulable: String? = null,
        val taskCategory: String? = null,
        /** New 2026-11-28: absent = any. Read since 2026-11-29 where [hasCategory] is absent. */
        val taskHasCategory: String? = null,
        /** New 2026-11-29: absent = [taskHasCategory]'s, else any. */
        val hasCategory: String? = null,
        /** New 2026-11-29: absent = no window's added elements asked ([Filters.addedIn]). */
        val addedIn: String? = null,
        /** New 2026-11-29: absent = every window's ([Filters.addedInWindows]). */
        val addedInWindows: List<String>? = null,
        /** New 2026-12-05: absent = its context's ([Filters.actionsOf]); "" = off. */
        val actionsOf: String? = null,
        /** New 2026-12-09: absent = written before; "" = off ([Filters.menuOf]). */
        val menuOf: String? = null,
        /** New 2026-12-09: absent = written before; "" = off ([Filters.optionsOf]). */
        val optionsOf: String? = null,
        /** New 2026-12-09: absent = its caller's ([Filters.pickable]). */
        val pickable: Boolean? = null,
        /** New 2026-12-16: absent = every interval ([Filters.notIncludedInOthers]). */
        val notIncludedInOthers: Boolean = false,
        /** New 2026-12-09: absent = the search bar's row alone ([Config.pinned]). */
        val pinned: List<String>? = null,
        /** New 2026-12-09: by setting name, the row a filter starts at ([Config.filtersFrom]); absent = after the pinned rows. */
        val filtersFrom: Map<String, Int> = emptyMap(),
        /**
         * New 2026-11-29: absent = written before the added elements list was configured by its filters
         * ([healedAddedList]); a configuration written since writes it, on or off.
         */
        val addedListMode: Boolean? = null,
        /** New 2026-12-05: absent = its context's default ([Config.clickAdds]). */
        val clickAdds: Boolean? = null,
        val categoryHasRules: String? = null,
        val periodOrigin: String? = null,
        /** New 2026-10-11: absent from an older build's = any drawing, no resilience asked. */
        val periodDrawing: String? = null,
        val periodResilience: String? = null,
        val periodResilienceTask: String? = null,
        val alarmState: String? = null,
        val alarmDays: List<Int> = emptyList(),
        /** New 2026-11-27: absent from an older build's = any day. */
        val datedOnDays: List<Int> = emptyList(),
        /** New 2026-11-28: absent from an older build's = no bound. */
        val datedFromMillis: Long? = null,
        val datedUntilMillis: Long? = null,
        /** New 2026-11-28: absent from an older build's = any day. */
        val checkedOnDays: List<Int> = emptyList(),
        /** New 2026-11-28: absent from an older build's = the name. */
        val lettersIn: String? = null,
        /** New 2026-11-28: absent from an older build's = any letters. Place (1 = first) to its letter. */
        val letters: Map<Int, String> = emptyMap(),
        /** New 2026-12-01: absent from an older build's = any number of rows, read of the context itself. */
        val rowsListedFrom: Int? = null,
        val rowsListedUntil: Int? = null,
        val rowsListedOf: String? = null,
        /** New 2026-12-01: absent from an older build's = any category of a context's ▾. */
        val arrowCategories: List<String> = emptyList(),
        val timerState: String? = null,
        /** New 2026-09-26: absent from what an older build stored, which reads as any. */
        val chronoState: String? = null,
        /** New 2026-10-03: absent from an older build's = any. */
        val quotaRepeats: String? = null,
        val reminderRepeats: String? = null,
        val historyCategory: String? = null,
        val historyWindow: String? = null,
        val historyUndone: String? = null,
        /** New 2026-10-06: absent = any. */
        val historyEngine: String? = null,
        /** New 2026-10-03: absent from what an older build stored, which reads as any. */
        val historyChangedKinds: List<String> = emptyList(),
        /** New 2026-10-03: absent = any element. */
        val historyChangedElement: String? = null,
        /** New 2026-11-28: absent from an older build's = any change. */
        val windowChanges: List<String> = emptyList(),
        val relationSection: String? = null,
        val shortcutRebound: String? = null,
        /** New 2026-09-26: absent from what an older build stored, which reads as any. */
        val windowStatus: String? = null,
        /** New 2026-12-16: absent from what an older build stored, which reads as any device. */
        val windowDevice: String? = null,
        /** New 2026-09-26: absent = shown. */
        val windowDuplicates: String? = null,
        /** New 2026-11-22: absent from an older build's = any type. */
        val windowListedKinds: List<String> = emptyList(),
        /** New 2026-11-22: absent = made in any window. */
        val historyMadeInWindow: String? = null,
        /** Null = never stored (a configuration written before sorting): the default list. */
        val sortMethods: List<StoredSortMethod>? = null,
        /** New 2026-10-30: absent from an older build's = following the default, as a window just opened does. */
        val sortFollowsDefault: Boolean = true,
        /** The first sorting shape's fields — read only, when [sortMethods] is absent ([Config.decode]). */
        val sort: String? = null,
        val sortDescending: Boolean = false,
        val kindSorts: Map<String, StoredLegacySort> = emptyMap(),
        /** New 2026-09-27 (the calendar filters, the added elements): absent from an older build's = any / none. */
        val taskOnCalendar: String? = null,
        /** A DAY (`YYYY-MM-DD`), as builds before 2026-10-11 stored the bound: read, never written any more. */
        val taskBoxesFrom: String? = null,
        val taskBoxesUntil: String? = null,
        /** New 2026-10-11: the bound as an instant. Absent from an older build's (which has the day above, or none). */
        val taskBoxesFromMillis: Long? = null,
        val taskBoxesUntilMillis: Long? = null,
        val periodOnCalendar: String? = null,
        val periodBoxesFrom: String? = null,
        val periodBoxesUntil: String? = null,
        val periodBoxesFromMillis: Long? = null,
        val periodBoxesUntilMillis: Long? = null,
        val added: List<String> = emptyList(),
        /** New 2026-11-21: absent = added from no field's caller ([Config.addedFor]). */
        val addedFor: String? = null,
        /** New 2026-10-01: absent from an older build's = no filter, the first period. */
        val actionQuery: String = "",
        /** New 2026-10-10: absent from an older build's = every group of actions open. Read no more since 2026-11-12. */
        val collapsedActionGroups: List<String> = emptyList(),
        /** New 2026-11-12: absent = every row of the actions section at its default ([Config.toggledActionRows]). */
        val toggledActionRows: List<String> = emptyList(),
        /** New 2026-11-25: absent = no row pinned ([Config.pinnedActionRow]). */
        val pinnedActionRow: String? = null,
        /** New 2026-11-26: absent = no row a pin opened ([Config.pinOpenedRows]). */
        val pinOpenedRows: List<String> = emptyList(),
        /** New 2026-12-09: absent = [DEFAULT_PIN_WHEN] ([Config.pinWhen]); an empty list is none. */
        val pinWhen: List<StoredPinWhen>? = null,
        /** New 2026-12-12: absent = in edit mode ([Config.barInEditMode]). */
        val barInEditMode: Boolean = true,
        /** New 2026-12-16: absent = no check box ([Config.checkBoxes]). */
        val checkBoxes: Boolean = false,
        /** New 2026-11-12: absent = the actions grouped, closed, the bar sorting ([Config.actionsGrouped]…). */
        val actionsGrouped: Boolean = true,
        val actionsExpanded: Boolean = false,
        /** New 2026-12-08: absent from older configs = the existing behavior, showing children of expanded rows. */
        val showExpandedChildren: Boolean = true,
        /** New 2026-11-27: absent = its context's default ([Config.navigationTree]). */
        val navigationTree: Boolean? = null,
        /** New 2026-12-22: absent = off ([Config.categoryTree]). */
        val categoryTree: Boolean = false,
        /** New 2026-12-27: absent = the app's order, and the sub-lists under their rows ([Config.categoryOrder], [Config.expandInPopup]). */
        val categoryOrder: List<String> = emptyList(),
        val expandInPopup: Boolean = false,
        val actionSearchSortsOnly: Boolean = true,
        val menuCustomizing: Boolean = false,
        /** New 2026-11-14: absent = no order dragged ([Config.arranged]). */
        val arranged: List<String> = emptyList(),
        /** New 2026-11-12: absent = no drop button ([Config.dropButtons]). */
        val dropButtons: Boolean = false,
        /** New 2026-11-19: absent = the menu button keeps what it kept ([Config.buttonFollowsExpansion]). */
        val buttonFollowsExpansion: Boolean = false,
        /** New 2026-11-25: absent = no separator ([Config.separators]). */
        val separators: Boolean = false,
        /** New 2026-11-27: absent = the right-click opens the row menu ([Config.rightClickChecksAlone]). */
        val rightClickChecksAlone: Boolean = false,
        /** New 2026-12-20: absent = off ([Config.userDragOnCalendarOption]). */
        val userDragOnCalendarOption: Boolean = false,
        /** New 2026-12-01: absent from an older build's = no text at the left of a row ([Config.rowText]). */
        val rowTextAt: Int? = null,
        val rowText: String? = null,
        /** New 2026-11-27: absent = the code's size ([Config.size]); one side missing, none is read. */
        val sizeWidthDp: Int? = null,
        val sizeHeightDp: Int? = null,
        val sizeMaxWidthPercent: Int? = null,
        val sizeMaxHeightPercent: Int? = null,
        /** New 2026-11-25: absent = every entry the code gives ([Config.entries]). */
        val entries: List<String> = emptyList(),
        /** New 2026-11-22: absent = the default row ([Config.rowLayout]); a part this build does not know is skipped. */
        @kotlinx.serialization.SerialName("taskRowLayout")
        val rowLayout: List<String> = emptyList(),
        /** New 2026-10-11: absent from an older build's = the actions in their own order. */
        val actionSearch: String = "",
        /** New 2026-10-11: absent = no block picked in "Blocks on the calendar". */
        val pickedBlocks: List<String> = emptyList(),
        /** New 2026-10-12: absent = no timer picked in "Lowest countdown" (it then shows the lowest one). */
        val pickedTimers: List<String> = emptyList(),
        /** New 2026-10-12: absent = each timer of "Lowest countdown" as a block, not on one row. */
        val compactTimers: Boolean = true,
        /** New 2026-10-14: absent = no chrono picked in "Highest count" (it then shows the highest one). */
        val pickedChronos: List<String> = emptyList(),
        /** New 2026-10-14: absent = each chrono's run as a block, not on one row. */
        val compactChronos: Boolean = false,
        val resiliencePeriod: String? = null,
        /** New 2026-10-01 (the calendar filter): absent = off, no position, not from the calendar. */
        val calendarAddOn: Boolean = false,
        val calendarAddAtMillis: Long? = null,
        /** New 2026-10-07 (the calendar filter's third state): absent = the filter keeps whatever can be added. */
        val calendarAddKeeping: Boolean = false,
        val calendarClickMillis: Long? = null,
        /** New 2026-11-12 (the calendar element's view): absent = the opening day, the account's display, nothing shown. */
        val calendarDay: String? = null,
        val calendarDayMode: Boolean? = null,
        val calendarView: String = "",
        /** New 2026-10-01 (the calendar's "edit…"): absent = off, no position. */
        val calendarAtOn: Boolean = false,
        val calendarAtMillis: Long? = null,
        /** New 2026-10-04 (the notifications window): absent = every notification. */
        val notificationsSinceMillis: Long? = null,
        /** New 2026-10-05: absent = from anything; a source this build does not know is dropped. */
        val notificationSources: List<String> = emptyList(),
        /** New 2026-10-05 (the calendar blocks, "Add to the calendar"'s start and end): absent = every block, nothing said. */
        val blocksOf: List<String> = emptyList(),
        /** New 2026-11-02: absent = no element kept out, none always in. */
        val excludedElements: List<String> = emptyList(),
        val includedElements: List<String> = emptyList(),
        /** New 2026-11-12: absent = no parent filter; a kind this build does not know is dropped. */
        val noParentOfKinds: List<String> = emptyList(),
        /** New 2026-11-12: absent = the parents of nothing asked. */
        val parentsOf: List<String> = emptyList(),
        /** New 2026-11-28: absent from an older build's = any. */
        val childrenOf: List<String> = emptyList(),
        val changedFromMillis: Long? = null,
        val changedUntilMillis: Long? = null,
        /** New 2026-11-13: absent = the direct parents (1); 0 = at any distance. */
        val parentDistance: Int = 1,
        /** New 2026-11-20: absent = no task the evolutions' involvement order is measured against. */
        val involvementOf: List<String> = emptyList(),
        /**
         * New 2026-11-16 ("Where to search"): absent = the names alone, as before; a field this build does not know is
         * dropped. [childDistance] absent = the direct children.
         */
        val searchIn: List<String>? = null,
        val searchChildren: Boolean = false,
        val childSearchIn: List<String>? = null,
        val childDistance: Int = 1,
        val placeStartMillis: Long? = null,
        val placeEndByDelta: Boolean = true,
        val placeEndMillis: Long? = null,
        /** New 2026-12-05: how many new tasks a "New task" row among the added lays ([Placement.newTasks]); absent = 1. */
        val placeNewTasks: Int? = null,
        /**
         * New 2026-10-19, replacing `placeLengthMillis` (always written, so never known to be stated): absent = no
         * length stated, the added elements' own stands.
         */
        val placeStatedLengthMillis: Long? = null,
        val placeStatedOverMillis: Long? = null,
        /** New 2026-10-18 (the Claude Code logs page): absent = the Task Scheduler's window, no filter on the logs. */
        val page: String = "",
        /** New 2026-11-27: absent = opened in no context ([Config.context]). */
        val context: String? = null,
        /** New 2026-10-18: absent = opened from no Search window. */
        val openedFrom: String? = null,
        /** New 2026-11-02: absent = the window comes from no element. */
        val elementSource: String? = null,
        /** New 2026-11-13: absent = no window drawn inside this one holds a configuration of its own. */
        val inside: Map<String, String> = emptyMap(),
        /** New 2026-11-02: absent = no completion list. */
        val completion: String? = null,
        /** New 2026-11-04: absent = every type offered, as before the switch ([Config.pageTypesOnly]). */
        val pageTypesOnly: Boolean = false,
        /** New 2026-11-04: absent = nothing known of when a configuration changed ([Config.settingsChangedAt]). */
        val settingsChangedAt: Map<String, Long> = emptyMap(),
        /** New 2026-11-04: absent = the case ignored and any part of a word matched, as before ([Filters.matchCase]). */
        val matchCase: Boolean = false,
        val wholeWord: Boolean = false,
        /** New 2026-11-06: absent = the bars read as text, and the window's own bar alone ([Config.extraQueries]). */
        val regex: Boolean = false,
        val extraQueries: List<String> = emptyList(),
        val queryFormula: String = "",
        val claudeProject: String? = null,
        val claudeFromMillis: Long? = null,
        val claudeUntilMillis: Long? = null,
    )

    @Serializable
    private data class StoredLegacySort(val key: String? = null, val descending: Boolean = false)

    @Serializable
    private data class StoredPinWhen(val action: String = "", val kind: String = "", val count: Int? = null)

    @Serializable
    private data class StoredSortMethod(val kind: String? = null, val key: String = "", val descending: Boolean = false)

    /**
     * Stored [ConfigurationSearch]. What only the configurations window by group and type wrote (`query`, `frozenKinds`,
     * `collapsedGroups`, `pages`; `tree`, 2026-11-22 alone; `showFiltersOn`, 2026-09-25 → 2026-10-11) is read past.
     */
    @Serializable
    private data class StoredConfigurationSearch(
        val kinds: List<String> = Kind.entries.map { it.name },
        val onlyResultKinds: Boolean = false,
        val target: String = "Search",
        /** New 2026-10-31: absent = written before the logs' kinds could be checked here, so [kinds] says nothing of them. */
        val logKindsKnown: Boolean = false,
    )

    private val configJson = Json { ignoreUnknownKeys = true }

    const val PATH_SEPARATOR: String = " / "

    fun pathLabel(path: List<String>): String = path.joinToString(PATH_SEPARATOR)

    /**
     * User rule 2026-11-25, the row menu's "copy path": the path of the cells [ancestors] names, outermost first — the
     * clicked cell last, the path including it; each its title, or its task's id where it has none ([pathSegment]) — read as a task row's path reads ([allPathsInAnyTree]): the tree's label, then each title.
     * When the first of them is not in the live tree's first list (a Search window's sub-tree starts lower), the live
     * tree's cells above it come first ([SchedulerDomain.ancestorsOfCell]).
     */
    fun cellPathLabel(state: SchedulerState, ancestors: List<CellId>): String {
        val first = ancestors.firstOrNull()
        val above =
            if (first == null || first in state.lists[state.rootListId]?.cellIds.orEmpty()) emptyList()
            else SchedulerDomain.ancestorsOfCell(state, first).orEmpty()
        val titles = (above + ancestors).mapNotNull { id ->
            state.cells[id]?.taskId?.takeUnless(SchedulerDomain::isRootTask)?.let { pathSegment(state.tasks[it]?.title, it.value) }
        }
        return pathLabel(listOf(liveRootLabel(state)) + titles)
    }

    /** User rule 2026-11-25: one segment of a copied path — the element's title, its id where it has none. */
    fun pathSegment(title: String?, id: String): String = title?.takeIf { it.isNotBlank() } ?: id

    /**
     * User rule 2026-11-25: **what Ctrl+C (and the row menu's "copy id") copies of a row's element** — a task's id in the
     * reference shape a paste turns back into the task ([SchedulerDomain.TASK_ID_REFERENCE_PREFIX]), any other element's
     * key, its kind and id.
     */
    fun copiedId(key: String): String =
        if (key.substringBefore('/') == Kind.Task.name) SchedulerDomain.TASK_ID_REFERENCE_PREFIX + key.substringAfter('/') else key

    /** Shortest first, then alphabetically — PRD §4's order for paths, so the two menus rank alike. */
    private val pathOrder: Comparator<List<String>> =
        compareBy<List<String>>({ it.size }, { pathLabel(it) })

    // ----- The trees ------------------------------------------------------------------------------

    /** One task tree, walked the same way whether it is the live one or a stored one. */
    private class TreeSource(
        val cells: Map<CellId, Cell>,
        val lists: Map<CellListId, CellList>,
        val tasks: Map<TaskId, Task>,
        val rootListId: CellListId,
        val rootLabel: String,
    )

    /**
     * The live tree's root segment: **the root task's own title**, as its element is named — a path is the titles of the
     * task's parents, and the parent of a task at the top is the global root (anomaly 2026-11-16: *"it says
     * 'tree-2026-10-20 / Very Short Term'. However, when I go to the list of parents of 'Very Short Term', it is not a task
     * element named 'tree-2026-10-20', but one named 'root'"*). It was the active tree's name, then (user rule 2026-11-13)
     * the top task's tree name: neither is an element above the task. Never blank — a path that starts with nothing reads
     * as a path that starts with its second segment.
     */
    private fun liveRootLabel(state: SchedulerState): String =
        state.tasks[WellKnownIds.ROOT_TASK]?.title?.takeIf { it.isNotBlank() } ?: SchedulerDomain.ROOT_TASK_TITLE

    /** The one tree (user rule 2026-11-16: every task tree is a task under the root, [TaskTreesAsTasks]). */
    private fun sources(state: SchedulerState): List<TreeSource> =
        listOf(TreeSource(state.cells, state.lists, state.tasks, state.rootListId, liveRootLabel(state)))

    /**
     * Every task [source] holds, with its shortest path. Breadth-first with each list visited once — the walk
     * [SchedulerDomain.shortestTaskTreePaths] does, with the same membership predicate (a cell whose task has
     * no title is an empty cell, and holds nothing), so "in the tree" means the same thing here as everywhere.
     * Linear in the tree, and EXACT: this is what decides that a task left, so it must never be truncated.
     */
    private fun shortestPaths(source: TreeSource): Map<TaskId, List<String>> {
        val shortest = HashMap<TaskId, List<String>>()
        val visited = hashSetOf(source.rootListId)
        var frontier = listOf(source.rootListId to listOf(source.rootLabel))
        while (frontier.isNotEmpty()) {
            val next = ArrayList<Pair<CellListId, List<String>>>()
            for ((listId, prefix) in frontier) {
                val list = source.lists[listId] ?: continue
                for (cellId in list.cellIds) {
                    val taskId = source.cells[cellId]?.taskId ?: continue
                    val task = source.tasks[taskId] ?: continue
                    if (task.title.isEmpty()) continue
                    val at = prefix
                    if (!SchedulerDomain.isRootTask(taskId) && taskId !in shortest) shortest[taskId] = at
                    val childListId = task.childListId ?: continue
                    if (visited.add(childListId)) next.add(childListId to at + task.title)
                }
            }
            frontier = next
        }
        return shortest
    }

    /**
     * The tasks every task tree holds, each with the shortest path it has across all of them. Memoized on the
     * identity of what it reads, because the stamp below asks it of the state before AND after every edit
     * boundary, and each "after" is the next boundary's "before".
     */
    fun shortestPathsInAnyTree(state: SchedulerState): Map<TaskId, List<String>> {
        val key = ShapeKey(state)
        shortestMemo.lookup(key)?.let { return it }
        val merged = HashMap<TaskId, List<String>>()
        for (source in sources(state)) {
            for ((taskId, path) in shortestPaths(source)) {
                val known = merged[taskId]
                if (known == null || pathOrder.compare(path, known) < 0) merged[taskId] = path
            }
        }
        shortestMemo.store(key, merged)
        return merged
    }

    /** At most this many paths are listed for one task — mirrored parents multiply them. */
    const val MAX_PATHS_PER_TASK: Int = 50

    /** Cell visits the all-paths walk may make, whole account, before it stops listing. */
    private const val ALL_PATHS_VISIT_BUDGET: Int = 200_000

    /**
     * **Every** path of every task, in every task tree, shortest first. Unlike [shortestPaths] a list is
     * walked once per path that reaches it, which is the point (a task under a mirrored parent has one path
     * per occurrence of that parent), so it is bounded twice: [MAX_PATHS_PER_TASK] per task and a visit
     * budget for the whole walk. Level by level, so what a budget cuts off is the longest paths, never the
     * shortest — the one a row shows. Display only: membership is [shortestPathsInAnyTree]'s, which is exact.
     */
    fun allPathsInAnyTree(state: SchedulerState): Map<TaskId, List<List<String>>> {
        val found = HashMap<TaskId, MutableList<List<String>>>()
        var budget = ALL_PATHS_VISIT_BUDGET
        for (source in sources(state)) {
            // (list, path to it, the lists above it — a list may not contain itself, however the data says so)
            var frontier = listOf(Triple(source.rootListId, listOf(source.rootLabel), listOf(source.rootListId)))
            while (frontier.isNotEmpty() && budget > 0) {
                val next = ArrayList<Triple<CellListId, List<String>, List<CellListId>>>()
                for ((listId, prefix, chain) in frontier) {
                    val list = source.lists[listId] ?: continue
                    for (cellId in list.cellIds) {
                        if (--budget < 0) break
                        val taskId = source.cells[cellId]?.taskId ?: continue
                        val task = source.tasks[taskId] ?: continue
                        if (task.title.isEmpty()) continue
                        val at = prefix
                        if (!SchedulerDomain.isRootTask(taskId)) {
                            val paths = found.getOrPut(taskId) { mutableListOf() }
                            if (paths.size < MAX_PATHS_PER_TASK && at !in paths) paths.add(at)
                        }
                        val childListId = task.childListId ?: continue
                        if (childListId !in chain) next.add(Triple(childListId, at + task.title, chain + childListId))
                    }
                }
                frontier = next
            }
        }
        return found.mapValues { (_, paths) -> paths.sortedWith(pathOrder) }
    }

    /**
     * The cell of the LIVE tree standing at [path] for [taskId] — what "go to task tree" reveals when it is
     * asked from one path of a task's row (its path box, or one line of its list of paths) rather than from the
     * task as a whole. Null for a path through a stored tree (its first segment is that tree's name, not the
     * live one's), a stale path, or a task no longer there — the caller then falls back to the task's first
     * occurrence.
     *
     * Walked on demand (a right-click), never per keystroke: depth-first along the path's titles, each (list,
     * depth) once — titles repeat, so several cells may match a segment and each is tried in reading order.
     */
    fun occurrenceAtPath(state: SchedulerState, taskId: TaskId, path: List<String>): SchedulerDomain.TaskOccurrence? {
        val first = path.firstOrNull() ?: return null
        // The first segment names the root the path runs from: a stored tree's name is not the live root's title.
        if (first != liveRootLabel(state)) return null
        val titles = path.drop(1)
        val seen = HashSet<Pair<CellListId, Int>>()
        fun walk(listId: CellListId, depth: Int, ancestors: List<CellId>): SchedulerDomain.TaskOccurrence? {
            if (!seen.add(listId to depth)) return null
            val list = state.lists[listId] ?: return null
            for (cellId in list.cellIds) {
                val cellTaskId = state.cells[cellId]?.taskId ?: continue
                if (depth == titles.size) {
                    if (cellTaskId == taskId && SchedulerDomain.isSelectableCell(state, cellId)) {
                        return SchedulerDomain.TaskOccurrence(cellId, ancestors)
                    }
                    continue
                }
                val task = state.tasks[cellTaskId] ?: continue
                if (task.title != titles[depth]) continue
                val childListId = task.childListId ?: continue
                walk(childListId, depth + 1, ancestors + cellId)?.let { return it }
            }
            return null
        }
        return walk(state.rootListId, 0, emptyList())
    }

    // ----- The last path --------------------------------------------------------------------------

    /**
     * The paths of the tasks **stranded under a stamped task**. A task inside a detached parent's sub-tree
     * has no cell the tree can reach, but its path is the parent's [Task.lastTreePath], the parent's title,
     * and the titles between. Derived, never stored: that is what keeps a detached parent's rename from
     * rewriting (and pushing) every task under it (`ServerQuotaTest`, 2026-09-23).
     *
     * Walked from every seed in [seeds] (a task, and the path it stands at) through the live tree's sub-lists,
     * shortest path first (buckets by length), each list once; [inTree] tasks are skipped as answers but still
     * walked through. A seed reached from another seed gets an answer too, which is how a stamp is found
     * redundant.
     */
    private fun strandedPaths(
        state: SchedulerState,
        inTree: Set<TaskId>,
        seeds: Map<TaskId, List<String>>,
    ): Map<TaskId, List<String>> {
        val best = HashMap<TaskId, List<String>>()
        if (seeds.isEmpty()) return best
        val buckets = HashMap<Int, MutableList<Pair<CellListId, List<String>>>>()
        fun push(listId: CellListId, prefix: List<String>) {
            buckets.getOrPut(prefix.size) { mutableListOf() }.add(listId to prefix)
        }
        for ((taskId, path) in seeds) {
            val task = state.tasks[taskId] ?: continue
            task.childListId?.let { push(it, path + task.title) }
        }
        val visited = HashSet<CellListId>()
        var length = buckets.keys.minOrNull() ?: return best
        while (buckets.isNotEmpty()) {
            val batch = buckets.remove(length)
            length++
            if (batch == null) continue
            for ((listId, prefix) in batch) {
                if (!visited.add(listId)) continue
                val list = state.lists[listId] ?: continue
                for (cellId in list.cellIds) {
                    val taskId = state.cells[cellId]?.taskId ?: continue
                    val task = state.tasks[taskId] ?: continue
                    if (task.title.isBlank() || SchedulerDomain.isRootTask(taskId)) continue
                    if (taskId !in inTree && taskId !in best) best[taskId] = prefix
                    task.childListId?.let { push(it, prefix + task.title) }
                }
            }
        }
        return best
    }

    /** Every out-of-tree task's own stamp, keyed by task: the seeds [strandedPaths] walks from. */
    private fun ownStamps(state: SchedulerState, inTree: Set<TaskId>): Map<TaskId, List<String>> =
        state.tasks.values
            .filter { it.lastTreePath.isNotEmpty() && it.id !in inTree }
            .associate { it.id to it.lastTreePath }

    /**
     * The last path of every live task no task tree holds, as the row shows it: its own stamp, else the path
     * derived from a stamped task above it ([strandedPaths]). A task with neither has none.
     */
    fun lastPaths(state: SchedulerState): Map<TaskId, List<String>> {
        val inTree = shortestPathsInAnyTree(state).keys
        val stamps = ownStamps(state, inTree)
        return strandedPaths(state, inTree, stamps) + stamps
    }

    /**
     * [Task.lastTreePath] kept true across the reduction [before] to [after]: a task whose path could be told
     * before (in some task tree, or stranded under a stamped task) and cannot be told after is stamped with
     * the shortest path it had; a task back in a tree loses its stamp. Run by
     * [org.example.project.scheduler.state.SchedulerReducer.reduce] on the account's own state, never inside
     * a projection, whose re-rooted tree would read as every task leaving.
     *
     * **Only what cannot be derived is stamped.** A task that leaves together with a stamped ancestor whose
     * sub-list still holds it (the whole sub-tree of a detached parent) reads its path off that ancestor
     * ([strandedPaths]), so it gets no stamp of its own unless its own shortest path was shorter.
     *
     * **Only at edit boundaries**, like [SchedulerDomain.pruneDetachedTree]: renaming a parent passes through
     * a blank title between keystrokes, and a blank title holds nothing, so read mid-session its whole
     * sub-tree would leave the tree and come back. So while a session is open (the tree's or a Search
     * sub-tree's) nothing is stamped, and the reduction that closes one is measured from the tree the session
     * **started** on, which is what the gesture changed.
     *
     * Cheap when nothing structural moved (the common case: a tick, a selection): the tree fields are
     * compared by identity, and the tasks by title and sub-list only.
     */
    fun withLastTreePathsStamped(before: SchedulerState, after: SchedulerState): SchedulerState {
        if (before === after) return after
        if (after.editSession != null || after.searchEditSession != null) return after
        val session = before.editSession ?: before.searchEditSession
        val baseline =
            if (session == null) {
                before
            } else {
                // The projection's tree is the live one re-rooted, so its snapshot walked from the live root is
                // the live tree the session started on.
                val tree = session.treeBefore
                before.copy(cells = tree.cells, lists = tree.lists, tasks = tree.tasks)
            }
        if (!treeShapeChanged(baseline, after)) return after

        val was = lastPaths(baseline) + shortestPathsInAnyTree(baseline)
        val now = shortestPathsInAnyTree(after)
        // Tasks whose path could be told before and that have no stamp to tell it now.
        val leaving =
            was.filter { (taskId, _) ->
                val task = after.tasks[taskId]
                // A blank title is a cell being emptied, whose task the edit boundary purges: nothing to name.
                task != null && taskId !in now && task.title.isNotBlank() && task.lastTreePath.isEmpty()
            }
        val derived = strandedPaths(after, now.keys, ownStamps(after, now.keys) + leaving)

        var tasks: MutableMap<TaskId, Task>? = null
        fun put(task: Task) {
            val map = tasks ?: after.tasks.toMutableMap().also { tasks = it }
            map[task.id] = task
        }
        for ((taskId, path) in leaving) {
            if (derived[taskId] == path) continue
            put(after.tasks.getValue(taskId).copy(lastTreePath = path))
        }
        for (task in after.tasks.values) {
            if (task.lastTreePath.isNotEmpty() && task.id in now) put(task.copy(lastTreePath = emptyList()))
        }
        return tasks?.let { after.copy(tasks = it) } ?: after
    }

    /** Whether anything [shortestPathsInAnyTree] reads differs between [a] and [b]. */
    private fun treeShapeChanged(a: SchedulerState, b: SchedulerState): Boolean {
        if (a.cells !== b.cells || a.lists !== b.lists || a.rootListId != b.rootListId) return true
        if (a.tasks === b.tasks) return false
        if (a.tasks.size != b.tasks.size) return true
        for ((id, task) in b.tasks) {
            val old = a.tasks[id] ?: return true
            if (old.title != task.title || old.childListId != task.childListId) return true
        }
        return false
    }

    // ----- The results ----------------------------------------------------------------------------

    /**
     * One task row: its title, **every** path it has (shortest first — the first is the one shown), and
     * whether any task tree holds it. A task no tree holds has its last path ([lastPaths]) as its one path, or
     * none at all when it was cut by a build that did not keep it.
     */
    data class TaskResult(
        val taskId: TaskId,
        val title: String,
        val paths: List<List<String>>,
        val inTaskTree: Boolean,
        /**
         * User rule 2026-11-13: *"the tree action should be in all tasks belonging to a tree"* — the roots of the trees this
         * task belongs to (the tasks standing directly under the global root it stands under, itself if it is one), whose
         * names its "Tree name" edits. Empty: in no tree.
         */
        val treeRoots: Set<TaskId> = emptySet(),
        /** The node of the category tree this row is, where the task is a category there ([nodeKeyOf]). */
        val node: String? = null,
    ) : Result {
        override val kind: Kind get() = Kind.Task
        override val name: String get() = title
        val shownPath: List<String> get() = paths.firstOrNull().orEmpty()
        val hasSeveralPaths: Boolean get() = paths.size > 1
    }

    /**
     * **The rows of [kind] the account holds**, as a Search window lists them — the ONE source of rows, read by the search
     * ([results]) and by what names an element by its key ([resolve]): an element a list can show is an element its added
     * elements can hold (anomaly 2026-11-15). [withRoot]: the global root among the tasks; [windowTypesOnly]: one window
     * row per window type.
     */
    fun kindRows(
        state: SchedulerState,
        kind: Kind,
        query: String,
        allPaths: () -> Map<TaskId, List<List<String>>>,
        windows: List<WindowEntry> = emptyList(),
        schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(),
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        filters: Filters = Filters(),
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        withRoot: Boolean = false,
        windowTypesOnly: Boolean = false,
        /** User 2026-12-16: how many rows of a kind with no end ([ENDLESS_KINDS]) are listed — a list grows it as it is scrolled. */
        endlessCount: Int = ElementIntervals.PAGE,
    ): List<Result> =
        when {
            kind == Kind.Task -> taskResults(state, query, allPaths(), withRoot = withRoot)
            kind == Kind.Interval -> ElementIntervals.endless(state, endlessCount, filters.notIncludedInOthers).map { intervalResult(it, timeZone) }
                .filter { query.isBlank() || matchRank(it.name, query) != null }
            kind == Kind.IntervalBound -> ElementIntervals.endlessBounds(state, endlessCount, filters.notIncludedInOthers).map { boundResult(it, timeZone) }
                .filter { query.isBlank() || matchRank(it.name, query) != null }
            kind in CLAUDE_KINDS -> claudeResults(kind, query, claudeLogs, filters, timeZone)
            else -> itemResults(state, kind, query, windows = windows, windowTypesOnly = windowTypesOnly, schedulerRuns = schedulerRuns, claudeLogs = claudeLogs)
        }

    /**
     * User 2026-12-16: **the kinds whose list has no end** ([ElementIntervals]): listed after every other row (a sort orders
     * the part listed), as many as the list asks ([kindRows]' endlessCount) — unless "Not included in others" keeps the
     * stretches alone, a finite list.
     */
    val ENDLESS_KINDS: Set<Kind> = setOf(Kind.Interval, Kind.IntervalBound)

    /** Whether a list of [kinds] under [filters] has no end: more rows come as its end comes in view. */
    fun isEndless(kinds: Set<Kind>, filters: Filters): Boolean = !filters.notIncludedInOthers && kinds.any { it in ENDLESS_KINDS }

    /** An interval's row: its element's name, its two ends. */
    fun intervalResult(interval: ElementIntervals.Interval, timeZone: TimeZone): ItemResult =
        ItemResult(Kind.Interval, interval.id, interval.ownerName, dateTime(interval.startMillis, timeZone) + " → " + dateTime(interval.endMillis, timeZone))

    /** A bound's row: its element's name, its instant. */
    fun boundResult(bound: ElementIntervals.Bound, timeZone: TimeZone): ItemResult =
        ItemResult(Kind.IntervalBound, bound.id, bound.ownerName, dateTime(bound.atMillis, timeZone))

    /**
     * Every task of the account the search can name: the live tree's tasks (a tombstone and a detached
     * parent among them — alive on their records, not in any tree) and the tasks only a stored tree holds.
     * Never an untitled task, and the root task only [withRoot] (the search for what has no task parent,
     * [Filters.noParentOfKinds]): it is in the tree, with no path above it. [allPaths] is [allPathsInAnyTree], passed in
     * because it is a walk of every tree and the window computes it once per change of the trees, not once per keystroke
     * in the search bar.
     */
    /**
     * **Whether [taskId] is in a task tree**, as every task row says it ([TaskResult.inTaskTree]): the global root, which
     * holds them all and has no path above it, or a task some tree's path reaches ([paths]: a task's paths, by id — what
     * [shortestPathsInAnyTree] or [allPathsInAnyTree] answers). Anomaly 2026-11-19: the id rows of the edit menus said it
     * again by their own rule, and called the root "in no tree".
     */
    fun isInTaskTree(taskId: TaskId, paths: Map<TaskId, *>): Boolean = SchedulerDomain.isRootTask(taskId) || taskId in paths

    fun taskResults(
        state: SchedulerState,
        query: String,
        allPaths: Map<TaskId, List<List<String>>> = allPathsInAnyTree(state),
        withRoot: Boolean = false,
    ): List<TaskResult> {
        val inTree = shortestPathsInAnyTree(state)
        val lastPaths = lastPaths(state)
        // The trees each task belongs to (user rule 2026-11-13).
        val treeRoots = treeRootsByTask(state)
        return state.tasks.values
            .asSequence()
            .filter { (withRoot || !SchedulerDomain.isRootTask(it.id)) && it.title.isNotBlank() }
            .mapNotNull { task -> matchRank(task.title, query)?.let { rank -> rank to task } }
            .map { (rank, task) ->
                if (SchedulerDomain.isRootTask(task.id)) return@map rank to TaskResult(task.id, task.title, emptyList(), inTaskTree = isInTaskTree(task.id, inTree))
                val held = isInTaskTree(task.id, inTree)
                val paths =
                    if (held) {
                        allPaths[task.id]?.takeIf { it.isNotEmpty() } ?: listOf(inTree.getValue(task.id))
                    } else {
                        listOfNotNull(lastPaths[task.id])
                    }
                rank to TaskResult(task.id, task.title, paths, held, treeRoots = treeRoots[task.id].orEmpty())
            }
            .sortedWith(
                compareBy<Pair<Int, TaskResult>>(
                    { it.first },
                    // What a tree holds before what only the timeline remembers — the §4 menu's order too.
                    { if (it.second.inTaskTree) 0 else 1 },
                    { it.second.title.lowercase() },
                    { it.second.shownPath.size },
                    { pathLabel(it.second.shownPath) },
                ),
            )
            .map { it.second }
            .toList()
    }

    /**
     * A row of any other kind: the thing's name and one detail that tells two of the same name apart. [id] is
     * what the window's gestures act on — the category id, the kind itself, the alarm / timer / reminder id.
     */
    data class ItemResult(
        override val kind: Kind,
        val id: String,
        override val name: String,
        val detail: String,
        /** The node of a computed tree this row is ([nodeKeyOf]), where its element's key does not say it: a category at one of its places. */
        val node: String? = null,
    ) : Result

    /** What a [NavigationTree] knows [row] by: a category stands at several nodes, each holding other rows; any other row is its element. */
    fun nodeKeyOf(row: Result): String = (row as? ItemResult)?.node ?: (row as? TaskResult)?.node ?: keyOf(row)

    /**
     * User rule 2026-11-04: **a row's detail as drawn**: a workplace setup still being applied says "running", as a timer
     * does. Its run lives in memory (`WorkplaceRuns`), never in the state, so it is added where the row is drawn.
     */
    fun shownDetail(item: ItemResult, workplaceRunning: (String) -> Boolean): String =
        if (item.kind == Kind.WorkplaceSetup && workplaceRunning(item.id)) item.detail + " · running" else item.detail

    /** What a list of elements with no title is called ([ElementLists]). */
    const val UNTITLED_LIST: String = "(no title)"

    /** An md element's row detail (user rule 2026-11-19): what it is associated with, by the titles of their rows. */
    private fun mdDetail(state: SchedulerState, md: MdElement): String {
        if (md.of.isEmpty()) return "associated with nothing"
        val names = md.of.take(3).map { key ->
            val id = key.substringAfter('/')
            when (key.substringBefore('/')) {
                Kind.Task.name -> state.tasks[org.example.project.scheduler.model.TaskId(id)]?.title
                Kind.Md.name -> state.mdElements.firstOrNull { it.id == id }?.let(MdDomain::title)
                else -> null
            } ?: id
        }
        return "with " + names.joinToString(", ") + if (md.of.size > 3) " and ${md.of.size - 3} more" else ""
    }

    fun itemResults(
        state: SchedulerState,
        kind: Kind,
        query: String,
        /** For the history units' date and time: the device's own. */
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        /** The app's windows, for [Kind.Window] — `App`'s to know, not the state's. */
        windows: List<WindowEntry> = emptyList(),
        /** One row per window TYPE ([WindowDuplicates.Hidden]) rather than one per window. */
        windowTypesOnly: Boolean = false,
        /** The scheduler engine's runs, for [Kind.HistoryUnit] — the view model's to know (they are kept in memory only). */
        schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(),
        /** The Claude Code logs as last read — for the logs' app setting's detail ([AppSettingEntry.ClaudeLogs]). */
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
    ): List<ItemResult> {
        val items =
            when (kind) {
                // A task is a row of its own ([taskResults]); so is a log entry, searched in its whole text ([claudeResults]).
                Kind.Task, Kind.ClaudePrompt, Kind.ClaudeAnswer, Kind.ClaudeReasoning -> emptyList()
                // Listed by [kindRows], as many as the list asks: no end.
                Kind.Interval, Kind.IntervalBound -> emptyList()
                Kind.Category -> state.categories.map { category ->
                    val carriers = state.tasks.values.count { category.id in it.categoryIds }
                    val rules = category.rules.size
                    ItemResult(
                        kind,
                        category.id.value,
                        category.title,
                        plural(carriers, "task") + " · " + plural(rules, "rule"),
                    )
                }
                Kind.RestrictivePeriod -> listedPeriodKinds(state).map { periodKind ->
                    val placed = state.panels.count { it.restrictiveKind == periodKind }
                    val origin = if (PeriodKinds.isUserDefined(periodKind)) "your kind" else "default period"
                    ItemResult(kind, periodKind, UserRules.shownName(periodKind), origin + " · " + plural(placed, "period") + " placed")
                }
                Kind.Alarm -> state.alarms.map { alarm ->
                    val detail = hhmm(alarm.timeOfDayMinutes) + if (alarm.enabled) "" else " · off"
                    ItemResult(kind, alarm.id, alarm.label.ifBlank { "Alarm" }, detail)
                }
                Kind.Timer -> state.timers.map { timer ->
                    val detail =
                        TimerDomain.formatDuration(timer.durationSeconds) +
                            when {
                                timer.running -> " · running"
                                timer.paused -> " · paused"
                                else -> ""
                            }
                    ItemResult(kind, timer.id, timer.label.ifBlank { "Timer" }, detail)
                }
                Kind.WorkplaceSetup -> state.workplaceSetups.map { setup ->
                    ItemResult(kind, setup.id, setup.title.ifBlank { "Workplace setup" }, WorkplaceDomain.detail(setup))
                }
                Kind.Md -> state.mdElements.map { md ->
                    ItemResult(kind, md.id, MdDomain.title(md).ifBlank { "Md element" }, mdDetail(state, md))
                }
                Kind.Audio -> state.audios.map { ItemResult(kind, it.id, it.title.ifBlank { "Audio" }, AudioDomain.detail(it)) }
                Kind.Playlist -> state.playlists.map { ItemResult(kind, it.id, it.title.ifBlank { "Playlist" }, AudioDomain.detail(it)) }
                Kind.PresenceEvolution, Kind.MinimumEvolution -> PresenceEvolutions.shown(state, evolutionTargetOf(kind)).map { e ->
                    ItemResult(kind, e.id, PresenceEvolutions.title(state, e), PresenceEvolutions.detail(state, e))
                }
                Kind.Chrono -> state.chronos.map { chrono ->
                    val detail = when {
                        chrono.running -> "running"
                        chrono.paused -> "paused"
                        else -> "idle"
                    }
                    ItemResult(kind, chrono.id, chrono.label.ifBlank { "Chrono" }, detail)
                }
                Kind.Reminder -> state.chores.map { chore ->
                    ItemResult(kind, chore.id.ifEmpty { chore.title }, chore.title, reminderDetail(chore))
                }
                // The detail is what the quota IS (its amount and its loop), never where it stands: a result row is
                // not redrawn as time passes.
                Kind.Quota -> state.quotas.map { quota ->
                    val amount = (formatQuotaNumber(quota.amount) + " " + quota.unit).trim()
                    val loop = dateTime(quota.startMillis, timeZone) + " → " + dateTime(quota.endMillis, timeZone)
                    ItemResult(kind, quota.id, quota.title.ifBlank { "Quota" }, amount + " · " + loop + if (quota.repeats) " · repeats" else "")
                }
                // Every stack's units, as the History window lists them. The id is the unit's IDENTITY
                // ([historyUnitId]), which is what [historyUnitOf] reads back for the filters.
                Kind.HistoryUnit -> HistoryCategory.entries.flatMap { category ->
                    state.histories.forCategory(category).units.map { unit ->
                        // User rule 2026-11-22: the window by its id (`Search#3`), what "Made in window" and "Copy id" name.
                        val where = unit.window?.let { w -> w.label + unit.instance } ?: category.name
                        val undone = if (unit.undone) " · undone" else ""
                        ItemResult(kind, historyUnitId(category, unit), unit.delta.label, where + " · " + dateTime(unit.timeMillis, timeZone) + undone)
                    }
                } + schedulerRuns.map { run ->
                    // The scheduler engine's own entries: each set of rules it found, named by the event it was. The
                    // rule state it read and the rules it returned are the "Information" action's to show.
                    ItemResult(
                        kind,
                        schedulerRunId(run),
                        run.kind.label,
                        SCHEDULER_ENGINE_LABEL + " · " + dateTime(run.timeMillis, timeZone) + " · " + plural(run.rules.size, "rule"),
                    )
                }
                // The detail is where the block is: two blocks of one element are told apart by it, and it orders them.
                Kind.CalendarBlock -> calendarBlocks(state, timeZone).map { block ->
                    val span = dateTime(block.startMillis, timeZone) +
                        if (block.endMillis > block.startMillis) " → " + dateTime(block.endMillis, timeZone) else ""
                    ItemResult(kind, block.id, block.name, span)
                }
                Kind.Notification -> notificationIds(state.notificationLog).let { ids -> state.notificationLog.mapIndexed { index, entry ->
                    val said = entry.spoken?.takeIf { it.isNotBlank() && it != entry.message }?.let { " · said: $it" }.orEmpty()
                    ItemResult(
                        kind,
                        ids[index],
                        entry.title.ifBlank { "Notification" },
                        listOf(entry.message, dateTime(entry.timeMillis, timeZone)).filter { it.isNotBlank() }.joinToString(" · ") + said,
                    )
                } }
                // The Task relations window's own rows — the same pairs, the same sections, never a second reading.
                Kind.TaskRelation -> TaskRelationsDomain.rows(state).map { row ->
                    ItemResult(
                        kind,
                        relationId(row.key),
                        row.taskTitle + " in " + row.targetTitle,
                        relationSectionLabel(row.section) + (row.broken?.let { " · " + brokenLabel(it) } ?: ""),
                    )
                }
                Kind.Shortcut -> GlobalShortcut.entries.map { shortcut ->
                    val binding = state.shortcutBindings[shortcut] ?: shortcut.defaultBinding
                    val rebound = binding != shortcut.defaultBinding
                    ItemResult(kind, shortcut.name, shortcut.action, binding.chord + if (rebound) " · rebound" else "")
                } + windows.mapNotNull { entry ->
                    // The chords the user mapped to a window: each an element of its own, made with "New".
                    val mapping = entry.mapping ?: return@mapNotNull null
                    ItemResult(
                        kind, WINDOW_SHORTCUT_PREFIX + entry.id,
                        "Window: " + (mapping.windowTitle ?: "none chosen yet"), mapping.chord ?: "no chord yet",
                    )
                }
                // Each instance its own row — two copies of Search are two rows; the detail is where it stands.
                Kind.Window ->
                    windows.filter { it.mapping == null }.let { real ->
                        if (windowTypesOnly) {
                            windowTypeRows(real)
                        } else {
                            real.filterNot { it.placeholder }.map { window ->
                                ItemResult(kind, window.id, window.title, window.status.label + (window.configuration?.let { " · $it" } ?: ""))
                            } + peerWindowRows(state)
                        }
                    }
                Kind.Creation -> CREATABLE.map { made ->
                    ItemResult(kind, made.name, "New " + made.label, creationDetail(made))
                }
                Kind.AppSetting -> AppSettingEntry.entries.map { setting ->
                    ItemResult(kind, setting.name, setting.title, appSettingDetail(state, setting, claudeLogs))
                }
                Kind.Calendar -> listOf(calendarResult())
                // Every configuration of a Search window, named by its label, the type it is about beside it.
                // Only what a drop-down gives: the account holds none ([optionResults]).
                Kind.Option -> emptyList()
                // Only what "In the left-side menu of" lists ([Filters.menuOf]).
                Kind.MenuItem -> emptyList()
                // User rule 2026-11-25: the contexts, in the catalog's order ([ContextDomain.CONTEXTS]).
                Kind.Context -> ContextDomain.CONTEXTS.map { context ->
                    ItemResult(kind, context.id, context.title, if (state.contextDefaults.any { it.id == context.id }) "changed" else "")
                }
                // Only what the field of a number gives ([integerResults]).
                Kind.Integer -> emptyList()
                // Only what "Actions of the elements added in window" lists ([Filters.actionsOf], [ActionsSource]).
                Kind.Action -> emptyList()
                // Only what a list laid out as a tree gives ([navigationTreeOf]).
                Kind.Type -> emptyList()
                Kind.SearchConfiguration -> configurationCategories().map { node ->
                    // Navigable configuration entries come first: hovering one opens its derived children.
                    ItemResult(kind, CONFIGURATION_NODE_PREFIX + node.id, node.label, SettingRole.Group.label)
                } + Setting.entries.map { setting ->
                    // ...and its category ([SettingRole]).
                    ItemResult(kind, setting.name, setting.label, listOfNotNull(setting.section?.label ?: "general", roleOf(setting)?.label).joinToString(" · "))
                } + checkBoxOptionRows()
            }
        // An md element is found by its whole text, after what its title matches (user rule 2026-11-19).
        val mdTexts = if (kind == Kind.Md && query.isNotBlank()) state.mdElements.associate { it.id to it.text } else emptyMap()
        return items
            .mapNotNull { item ->
                (matchRank(item.name, query) ?: mdTexts[item.id]?.takeIf { it.contains(query.trim(), ignoreCase = true) }?.let { Int.MAX_VALUE })
                    ?.let { it to item }
            }
            .sortedWith(compareBy({ it.second.kind != Kind.SearchConfiguration || !it.second.id.startsWith(CONFIGURATION_NODE_PREFIX) }, { it.first }, { it.second.name.lowercase() }, { it.second.detail }))
            .map { it.second }
    }

    /**
     * The rows of one of the Claude Code logs' kinds ([CLAUDE_KINDS]): the entries of that kind whose WHOLE text holds
     * every term of [query] ([ClaudeLogSearch]), within the logs' filters, newest first. Named by their first line —
     * the rest is the actions' to show ([AddedAction.PromptText]…) — and told apart by when, in which project and which
     * session they were written.
     */
    fun claudeResults(
        kind: Kind,
        query: String,
        claudeLogs: ClaudeLogCatalog,
        filters: Filters = Filters(),
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): List<ItemResult> {
        val logKind = claudeLogKindOf(kind) ?: return emptyList()
        // Every row of the kind, newest first, made once for these logs: a keystroke only filters them.
        val rows =
            claudeLogs.memo(kind to timeZone) {
                claudeLogs.entries
                    .filter { it.second.kind == logKind }
                    .sortedByDescending { it.second.timeMillis ?: Long.MIN_VALUE }
                    .map { (session, entry) ->
                        val firstLine = entry.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
                        val detail =
                            listOfNotNull(
                                entry.timeMillis?.let { dateTime(it, timeZone) },
                                projectName(session.project),
                                session.title,
                            ).joinToString(" · ")
                        Triple(session, entry, ItemResult(kind, ClaudeLogCatalog.idOf(session, entry), firstLine.take(CLAUDE_NAME_LENGTH), detail))
                    }
            }
        val terms = ClaudeLogSearch.terms(query)
        return rows.mapNotNull { (session, entry, row) ->
            row.takeIf {
                (filters.claudeProject == null || session.project == filters.claudeProject) &&
                    (filters.claudeFrom == null || (entry.timeMillis ?: Long.MIN_VALUE) >= filters.claudeFrom) &&
                    (filters.claudeUntil == null || (entry.timeMillis ?: Long.MAX_VALUE) <= filters.claudeUntil) &&
                    ClaudeLogSearch.matches(entry, terms)
            }
        }
    }

    /** A project by the last folder of its path, as a row names it. */
    fun projectName(project: String): String = project.trimEnd('/', BACKSLASH).substringAfterLast('/').substringAfterLast(BACKSLASH)

    private const val BACKSLASH: Char = '\u005C'

    /** How much of an entry's first line its row is named by. */
    private const val CLAUDE_NAME_LENGTH = 200

    /** One row of the result list, whatever its kind. */
    sealed interface Result {
        val kind: Kind
        val name: String
    }

    /**
     * The result list for every kind in [kinds] (the drop-down's checked boxes): the same name first, then
     * names starting with the query, then the rest — across kinds, so an exact match is never buried under a
     * kind listed before it. Within one tier the kinds keep the drop-down's order, and each kind its own order
     * ([taskResults], [itemResults]). [allPaths] is read only when [Kind.Task] is checked.
     *
     * That is the base [sorts] are applied to, and so the last word on anything they leave tied. They are
     * applied from the least dominant up, each stably ([SortMethod]).
     */
    fun results(
        state: SchedulerState,
        kinds: Set<Kind>,
        query: String,
        allPaths: () -> Map<TaskId, List<List<String>>> = { allPathsInAnyTree(state) },
        filters: Filters = Filters(),
        sorts: List<SortMethod> = DEFAULT_SORTS,
        /** The app's windows, read only when [Kind.Window] is checked ([WindowEntry]). */
        windows: List<WindowEntry> = emptyList(),
        /** For the calendar filters' days: the device's own. */
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        /** The clock's instant: whether a timer can still end at the calendar filter's position ([calendarAddable]). */
        nowMillis: Long = 0L,
        /**
         * The kinds of the calendar's LAYER bands at an instant — the hatch read off the lock history, which is not in
         * the state — for the "is on the calendar at" filter ([calendarElementsAt]). `App` holds them.
         */
        layerKindsAt: (Long) -> Set<String> = { emptySet() },
        /** The scheduler engine's runs, read only when [Kind.HistoryUnit] is checked ([itemResults]). */
        schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(),
        /**
         * Where "Add to the calendar" would end what it lays ([Config.placement]) — what the calendar filter's
         * "without removing anything" state lays to see what it removes ([calendarAddKeepsEverything]). Null: an hour.
         */
        placement: Placement? = null,
        /** The added elements' own length ([placementDefaultLength]), which an unstated [placement] length is. */
        placementOwnLength: Long? = null,
        /** The Claude Code logs as last read, for the logs' kinds ([CLAUDE_KINDS]) — `App` reads them. */
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        /** The global root among the tasks: a picker that can pick it ("add a parent", user rule 2026-11-13). */
        withRoot: Boolean = false,
        /** The search bar's match case, whole word and regular expression ([Filters.queryOptions]). */
        match: TaskTreeSearch.Options = TaskTreeSearch.Options(),
        /** User rule 2026-11-06: the bars added to [query] and their formula ([Config.extraQueries], [SearchBarFormula]). */
        extraQueries: List<String> = emptyList(),
        queryFormula: String = "",
        /**
         * Anomaly 2026-11-14 (*"Sorting and filters from the ▾ of the added elements list do nothing"*): **the rows of a
         * list that is given, not searched** — the added elements — in the order given. They go through everything a
         * searched list does (the kinds checked, the bar, the filters, the sorting): one funnel, so a list of given rows
         * cannot answer its configuration differently. Null: the account is searched.
         */
        given: List<Result>? = null,
        /**
         * User rule 2026-11-16: **the search configurations as a tree lays them out** for the window it configures — its
         * "Recent", "Currently on"… ([configurationTree]) — in place of the ones every window has ([itemResults]), with
         * what each one holds ([ConfigurationRows.childrenOf]). Null: those every window has.
         */
        configurationRows: ConfigurationRows? = null,
        /** 1 while a context's own rows are listed for its facts ([contextRowFacts]): theirs are not listed again. */
        factsDepth: Int = 0,
        /**
         * User rule 2026-11-29: **the added elements of a window**, by its frame id or [ADDED_IN_THIS_WINDOW], in the order
         * added - what "Added in window" ([Filters.addedIn]) keeps and "when added to the window" orders. The filter keeps
         * those of the account; read from that window's list, not by a search of the account. Null: that window adds nothing.
         */
        addedRowsOf: (String) -> List<Result>? = { null },
        /** The order the rows were dragged into ([Config.arranged]), read by the sort "the order dragged into" ([SortKey.Arranged]). */
        arranged: List<String> = emptyList(),
        /**
         * User 2026-12-05: **the actions on the elements added in a window**, by its id or [ADDED_IN_THIS_WINDOW] - what
         * "Actions of the elements added in window" ([Filters.actionsOf]) lists. Null: that window adds nothing.
         */
        actionsOf: (String) -> ActionsSource? = { null },
        /**
         * User 2026-12-09: **the items of a left-side menu**, by its page or [MENU_OF_THIS_PAGE], in the menu's order (a
         * folder's open contents under it) — what "In the left-side menu of" ([Filters.menuOf]) lists. Null: no such menu.
         */
        menuItemsOf: (menu: String, query: String) -> List<Result>? = { _, _ -> null },
        /**
         * User 2026-12-09: **the entries the field that opened the window gives** ([OPTIONS_OF_CALLER]), in its order — what
         * "Entries of its field" ([Filters.optionsOf]) lists. Null: none given.
         */
        optionsOf: (String) -> List<Result>? = { null },
        /** User 2026-12-09: the tasks the field that opened the window can take, what "Can be picked here" keeps ([Filters.pickable]). */
        pickableTasks: Set<TaskId>? = null,
        /** User 2026-12-16: how many rows of each kind with no end are listed ([ENDLESS_KINDS]): the list grows it as it is scrolled. */
        endlessCount: Int = ElementIntervals.PAGE,
    ): List<Result> {
        val calendar = if (filters.readsCalendar) CalendarBoxes(state, timeZone, filters) else null
        // Several bars, or a regular expression: every row of the kinds is read, and the bars decide ([barsMatch]). One
        // plain bar keeps the kinds' own search, which also ranks what it finds.
        val bars = listOf(query) + extraQueries
        val severalBars = extraQueries.any { it.isNotBlank() }
        // User rule 2026-11-16: bars read against more than the names ([Filters.searchIn]) read every row of the kinds too.
        val whereWide = !filters.searchesNamesOnly
        val kindQuery = if (severalBars || match.regex || whereWide) "" else query
        // "Added in window": only that window's added elements - so they are where its rows are read from.
        val addedRows = filters.addedIn?.let { addedRowsOf(it).orEmpty() }
        // "Actions of the elements added in window": the rows of the actions those elements have, in their order.
        val actionRows = if (Kind.Action !in kinds) null else filters.actionsOf?.let { actionsOf(it)?.rows.orEmpty().map(::actionResultOf) }
        // "In the left-side menu of": that menu's items, found by the menu's own finder (a folder by its items too), and
        // nothing else — as "Added in window" lists that window's added elements alone.
        val menuRows = filters.menuOf?.let { menu -> if (Kind.MenuItem in kinds) menuItemsOf(menu, kindQuery).orEmpty() else emptyList() }
        val listed = given ?: addedRows?.let { added -> if (menuRows == null) added else menuRows.map(::keyOf).toSet().let { inMenu -> added.filter { keyOf(it) in inMenu } } }
        val base =
            (listed?.filter { it.kind in kinds && (kindQuery.isBlank() || matchRank(it.name, kindQuery) != null) }
                ?: filters.optionsOf?.let { field -> optionsOf(field).orEmpty().filter { it.kind in kinds && (kindQuery.isBlank() || matchRank(it.name, kindQuery) != null) } }
                ?: menuRows
                ?: Kind.entries
                .filter { it in kinds }
                .flatMap { kind ->
                    if (kind == Kind.SearchConfiguration && configurationRows != null) {
                        return@flatMap configurationRows.rowsUnder(filters.childrenOf).filter { kindQuery.isBlank() || matchRank(it.name, kindQuery) != null }
                    }
                    if (kind == Kind.Action && actionRows != null) {
                        return@flatMap actionRows.filter { kindQuery.isBlank() || matchRank(it.name, kindQuery) != null }
                    }
                    kindRows(
                        state, kind, kindQuery, allPaths, windows, schedulerRuns, claudeLogs, filters, timeZone,
                        // The global root is offered where it can be what is asked: what has no task parent, and the
                        // parents of some elements (anomaly 2026-11-14: a tree's root listed no parent) — the filter
                        // below keeps it only where it is one.
                        withRoot = withRoot || Kind.Task in filters.noParentOfKinds || filters.parentsOf.isNotEmpty(),
                        windowTypesOnly = filters.windowDuplicates == WindowDuplicates.Hidden,
                        endlessCount = endlessCount,
                    )
                }
                // A given list holds what it was given: no row offering to make an element.
                .let { rows -> rows + withCreatedKindRows(state, kinds, query, filters) })
                .let { rows ->
                    when {
                        whereWide -> {
                            // The children a row's are read once each, at the distance asked ([fieldsMatch]).
                            val children = HashMap<String, List<Result>>()
                            val childrenOf = { row: Result ->
                                children.getOrPut(keyOf(row)) {
                                    val tree = configurationRows?.takeIf { row.kind == Kind.SearchConfiguration }
                                    if (tree != null) {
                                        rowsBelow(listOf(row), filters.childDistance, ::keyOf) { tree.childrenOf((it as ItemResult).id) }
                                    } else {
                                        val keys = rowsBelow(listOf(keyOf(row)), filters.childDistance, { it }) { ElementTree.childrenOf(state, it, claudeLogs) }
                                        resolve(state, keys, allPaths, windows, schedulerRuns, claudeLogs)
                                    }
                                }
                            }
                            // A row's facts are read once, whatever the number of bars ([factsOf]).
                            val factMemo = HashMap<String, List<Pair<String, String>>>()
                            val facts = { row: Result -> factMemo.getOrPut(keyOf(row)) { factsOf(state, row, nowMillis, timeZone, factsDepth) } }
                            val answers = { row: Result, bar: String -> fieldsMatch(row, bar, filters, childrenOf, claudeLogs, facts) }
                            if (severalBars) rows.filter { row -> SearchBarFormula.evaluate(queryFormula, bars.size) { i -> answers(row, bars[i]) } }
                            else rows.filter { answers(it, query) }
                        }
                        severalBars -> rows.filter { row -> SearchBarFormula.evaluate(queryFormula, bars.size) { i -> barMatches(row, bars[i], match, claudeLogs) } }
                        match == TaskTreeSearch.Options() || query.isBlank() -> rows
                        else -> rows.filter { matchesWith(it, query, match, claudeLogs) }
                    }
                }
                .let { rows ->
                    // "Can be picked here": the tasks the field that opened the window can take, nothing else.
                    if (filters.pickable != true || pickableTasks == null) rows
                    else pickableKept(rows, pickableTasks)
                }
                .let { rows ->
                    // Anomaly 2026-11-15: a filter of a type keeps that type's elements alone — and the creation rows of
                    // those types alone (user 2026-11-28: the window-opening history units came with eleven "add …" rows).
                    val only = filters.onlyKinds ?: return@let rows
                    rows.filter { it.kind in only || (it.kind == Kind.Creation && Kind.entries.firstOrNull { k -> k.name == (it as? ItemResult)?.id } in only) }
                }
                .let { rows ->
                    val windowsById = if (!filters.isOn(Setting.WindowListedKindsSetting)) emptyMap() else windows.associateBy { it.id }
                    rows.filter { passes(state, it, filters, calendar, windowsById) }
                }
                .let { rows ->
                    // User rule 2026-11-12: no parent of the checked kinds — every element's parents read once.
                    // ...and only the parents of the given elements.
                    if (filters.noParentOfKinds.isEmpty() && filters.parentsOf.isEmpty() && filters.childrenOf.isEmpty() && filters.hasCategory == Tri.Any) return@let rows
                    val index = ElementTree.parentIndex(state)
                    // User 2026-12-18: a configuration of a ▾ tree has the parents that tree gives it too — "Currently on",
                    // "Recent"… are what the window is, not the account's ([ConfigurationRows.parentsOf]).
                    val parents: Map<String, Set<String>> =
                        if (configurationRows == null) index
                        else object : AbstractMap<String, Set<String>>() {
                            override val entries: Set<Map.Entry<String, Set<String>>> get() = index.entries
                            override fun get(key: String): Set<String>? {
                                val own = index[key]
                                if (!key.startsWith(Kind.SearchConfiguration.name + "/")) return own
                                val tree = configurationRows.parentsOf(key)
                                return if (tree.isEmpty()) own else own.orEmpty() + tree
                            }
                        }
                    // ...as far above them as the parent distance says.
                    val wanted =
                        if (filters.parentsOf.isEmpty()) null
                        else ElementTree.parentsWithin(parents, filters.parentsOf, filters.parentDistance.takeIf { it != PARENT_DISTANCE_HIGHEST })
                    rows.filter { row ->
                        val key = keyOf(row)
                        val above = parents[key].orEmpty()
                        (wanted == null || key in wanted) && above.none { ElementTree.kindOf(it) in filters.noParentOfKinds } &&
                            (filters.childrenOf.isEmpty() || above.any { it in filters.childrenOf }) &&
                            // "Has a category": carrying one is being its child, whatever the type.
                            (filters.hasCategory == Tri.Any || (filters.hasCategory == Tri.Yes) == above.any { ElementTree.kindOf(it) == Kind.Category })
                    }
                }
                .let { rows ->
                    // "Dated on": about every row, through the one date of a row.
                    if (!filters.isOn(Setting.DatedOnDays)) return@let rows
                    rows.filter { row ->
                        val at = dateOf(state, row) ?: return@filter false
                        Instant.fromEpochMilliseconds(at).toLocalDateTime(timeZone).dayOfWeek in filters.datedOnDays
                    }
                }
                .let { rows ->
                    // "Dated from" / "Dated until": about every row, through the same one date of a row.
                    if (!filters.isOn(Setting.DatedFrom) && !filters.isOn(Setting.DatedUntil)) return@let rows
                    rows.filter { row ->
                        val at = dateOf(state, row) ?: return@filter false
                        (filters.datedFrom == null || at >= filters.datedFrom) && (filters.datedUntil == null || at <= filters.datedUntil)
                    }
                }
                .let { rows ->
                    // "Changed from" / "Changed until": the elements a unit changed in the span, read off the one index.
                    if (!filters.isOn(Setting.ChangedFrom) && !filters.isOn(Setting.ChangedUntil)) return@let rows
                    rows.filter { row ->
                        changeTimesOf(state, keyOf(row)).any { at ->
                            (filters.changedFrom == null || at >= filters.changedFrom) && (filters.changedUntil == null || at <= filters.changedUntil)
                        }
                    }
                }
                .let { rows ->
                    // "Checked on": the rows a check box of which was checked on one of the weekdays, read off the one index.
                    if (!filters.isOn(Setting.CheckedOnDays)) return@let rows
                    rows.filter { row ->
                        checksOf(state, keyOf(row)).any { it.on && it.dayOfWeek(timeZone) in filters.checkedOnDays }
                    }
                }
                .let { rows ->
                    // "Letters at places": the letters at their places in the text chosen ([lettersTextOf]).
                    if (!filters.isOn(Setting.LettersAt)) return@let rows
                    rows.filter { row -> lettersAnswer(filters.letters, lettersTextOf(state, row, filters.lettersIn, nowMillis, timeZone)) }
                }
                .let { rows ->
                    // "Rows it lists": a context's list, or its opener's, counted through the one [contextRows].
                    if (!filters.isOn(Setting.RowsListed)) return@let rows
                    rows.filter { row ->
                        val id = (row as? ItemResult)?.id?.takeIf { row.kind == Kind.Context } ?: return@filter false
                        val counted = (if (filters.rowsListedOf == ROWS_LISTED_OPENER) ContextDomain.openerOf(id) else id) ?: return@filter false
                        val n = contextRows(state, counted, nowMillis, timeZone).size
                        (filters.rowsListedFrom == null || n >= filters.rowsListedFrom) && (filters.rowsListedUntil == null || n <= filters.rowsListedUntil)
                    }
                }
                .let { rows ->
                    // "Its ▾ has the category": the categories linked to the context its ▾ opens in.
                    if (!filters.isOn(Setting.ArrowCategory)) return@let rows
                    val byContext = ContextDomain.categoriesByContext(state.elementLinks)
                    val wanted = filters.arrowCategories.map { it.substringAfter('/') }.toSet()
                    rows.filter { row ->
                        val id = (row as? ItemResult)?.id?.takeIf { row.kind == Kind.Context } ?: return@filter false
                        ContextDomain.arrowsOf(id).any { arrow -> byContext[arrow].orEmpty().any { it in wanted } }
                    }
                }
                .let { rows ->
                    // The blocks of the given elements: each block's element read once, not once per row.
                    if (filters.blocksOf.isEmpty() || rows.none { it.kind == Kind.CalendarBlock }) return@let rows
                    val owners = calendarBlocks(state, timeZone).associate { it.id to it.owner }
                    rows.filter { it.kind != Kind.CalendarBlock || owners[(it as? ItemResult)?.id] in filters.blocksOf }
                }
                .let { rows ->
                    // The calendar filter: about every kind, so asked of every row, once the instant's kinds are read.
                    val at = filters.calendarAddAt ?: return@let rows
                    val addable = rows.filter { calendarAddable(state, it, at, nowMillis) }
                    if (!filters.calendarAddKeeping) return@let addable
                    // The stricter state: a task the periods there refuse could only stand by removing them
                    // ([calendarTaskStandsIn]), and what the add itself would leave in place is asked of the add's
                    // own reducer.
                    val kindsAt = calendarKindsAt(state, at)
                    val end = placementEnd(placement ?: Placement(), at, placementOwnLength)
                    val around = calendarAddSurroundings(state, at, end)
                    addable.filter {
                        calendarTaskStandsIn(state, it, kindsAt) && calendarAddKeepsEverything(around, it, at, end, timeZone)
                    }
                }
                .let { rows ->
                    // The "is on the calendar at" filter: the keys of what is there, read once.
                    val at = filters.calendarAt ?: return@let rows
                    val there = calendarElementsAt(state, at, timeZone, layerKindsAt)
                    rows.filter { keyOf(it) in there }
                }
                .let { rows ->
                    // User rule 2026-11-02: last, since it overrides all of the above. An included element stands in the
                    // list whatever kept it out; one the search does not find goes after those it does ([matchRank]).
                    val excluded = filters.excludedElements
                    val included = filters.includedElements
                    if (excluded.isEmpty() && included.isEmpty()) return@let rows
                    val kept = rows.filterNot { keyOf(it) in excluded && keyOf(it) !in included }
                    val listed = kept.mapTo(HashSet(), ::keyOf)
                    kept + resolve(state, included.filterNot { it in listed }.sorted(), allPaths, windows, schedulerRuns, claudeLogs)
                }
                // Stable: ties keep the kind order and each kind's own order.
                .sortedBy { matchRank(it.name, query) ?: Int.MAX_VALUE }
                // User 2026-12-16: a kind with no end is listed after every other row, or nothing would come after it.
                .let { rows -> if (!isEndless(kinds, filters)) rows else rows.partition { it.kind !in ENDLESS_KINDS }.let { (rest, endless) -> rest + endless } }
        if (sorts == DEFAULT_SORTS) return base
        // User rule 2026-11-16, "tree order": the place of each row in the tree it comes from.
        val treeOrder = (given ?: configurationRows?.rowsUnder(filters.childrenOf))?.withIndex()?.associate { (i, row) -> keyOf(row) to i }.orEmpty()
        // "When added to the window": the place of each row in the added elements of the window "Added in window" names.
        val addedOrder =
            if (sorts.none { it.key == SortKey.AddedOrder }) emptyMap()
            else (addedRows ?: addedRowsOf(ADDED_IN_THIS_WINDOW)).orEmpty().withIndex().associate { (i, row) -> keyOf(row) to i }
        val keys = SortValues(state, query, treeOrder, filters.involvementOf, addedOrder, arranged.withIndex().associate { (i, key) -> key to i })
        var rows = base
        for (method in sorts.asReversed()) {
            val kind = method.kind
            if (kind == null) {
                rows = sortedBy(rows, method, keys)
                continue
            }
            // Only this kind's rows move, and only into the places this kind's rows held.
            val places = rows.indices.filter { rows[it].kind == kind }
            if (places.size < 2) continue
            val sorted = sortedBy(places.map { rows[it] }, method, keys)
            rows = rows.toMutableList().also { list -> places.forEachIndexed { i, place -> list[place] = sorted[i] } }
        }
        return rows
    }

    /**
     * User rule 2026-10-30: **a creation row has two types** — the creation kind, and the kind of the element it makes.
     * So a search of the kinds [kinds] lists the creation rows of the checked kinds even with the creation kind itself
     * unchecked (with it checked, [itemResults] lists every one already, and none twice). Each is the very row the
     * creation kind lists, matched against [query] like it — and not listed by a kind one of whose filters is on: the
     * element it would make is none of those the filter keeps.
     */
    private fun withCreatedKindRows(state: SchedulerState, kinds: Set<Kind>, query: String, filters: Filters): List<Result> {
        if (Kind.Creation in kinds) return emptyList()
        val made = CREATABLE.filter { kind -> kind in kinds && Setting.entries.none { it.section == kind && filters.isOn(it) } }
        if (made.isEmpty()) return emptyList()
        return itemResults(state, Kind.Creation, query).filter { row -> made.any { it.name == row.id } }
    }

    /**
     * **The Search window's list** (user rule 2026-10-06): [rows] — and, where ONE kind alone is checked and nothing of
     * it is found, that kind's "creation" row, so a search that finds nothing offers to make the thing looked for. The
     * row is the very one the "creation" kind lists ([itemResults]), opened and added like it. A kind the user cannot
     * make (a history unit, a notification, a shortcut…) has none, and its list stays empty; so does a list of several
     * kinds, where there is no one thing to make.
     */
    /** User rule 2026-11-04: a task cell's Edit Mode lists its tasks by title ([pickerRows]). */
    val PICKER_SORTS: List<SortMethod> = listOf(SortMethod(null, SortKey.Name))

    /**
     * User rule 2026-11-04: **the list of the Search window a task cell's Edit Mode shows** (`SearchPicker`): the task
     * elements of [found] the cell may take ([eligible]), in [found]'s order (by their title, [PICKER_SORTS]), and,
     * where it can change task ([creation]), the task kind's creation row first, whatever is typed: its click gives the
     * cell a new task of the same title, a task row's gives it that task.
     */
    fun pickerRows(state: SchedulerState, found: List<Result>, eligible: Set<TaskId>, creation: Boolean): List<Result> =
        withPickerCreation(state, pickableKept(found, eligible), creation)

    /**
     * User 2026-12-09: **what a window's caller says of its configuration where the configuration says nothing** — a field
     * that picks a task ([picks]) opens it on "Can be picked here" ([Filters.pickable] null: never set); the user's off
     * (false) stays off.
     */
    fun withCallerDefaults(config: Config, picks: Boolean): Config =
        if (!picks || config.filters.pickable != null) config else config.copy(filters = config.filters.copy(pickable = true))

    /** "Can be picked here" ([Filters.pickable]): the task rows of [rows] the field can take — the one statement of it. */
    fun pickableKept(rows: List<Result>, eligible: Set<TaskId>): List<Result> = rows.filter { it is TaskResult && it.taskId in eligible }

    /**
     * User 2026-12-09: **a picker's list as its configuration gave it** ([rows]: "Can be picked here" applied or not, in
     * [results]), with the task kind's creation row first where the field can change task ([creation]).
     */
    fun withPickerCreation(state: SchedulerState, rows: List<Result>, creation: Boolean): List<Result> =
        if (!creation) rows else itemResults(state, Kind.Creation, "").filter { it.id == Kind.Task.name } + rows.filterNot { it.kind == Kind.Creation && (it as? ItemResult)?.id == Kind.Task.name }

    fun withCreationWhenEmpty(state: SchedulerState, rows: List<Result>, kinds: Set<Kind>): List<Result> {
        if (rows.isNotEmpty()) return rows
        val kind = kinds.singleOrNull()?.takeIf { it in CREATABLE } ?: return rows
        return itemResults(state, Kind.Creation, "").filter { it.id == kind.name }
    }

    /**
     * [rows] stably ordered by [sort]. Each row's key is read once (a comparison would read it again per pair),
     * and a row without a value for the key — a task no live cell holds has no priority, a tree no date —
     * goes last in either direction.
     */
    private fun sortedBy(rows: List<Result>, sort: SortMethod, keys: SortValues): List<Result> {
        if (rows.size < 2) return rows
        val keyed = rows.map { it to keys.of(it, sort.key) }
        @Suppress("UNCHECKED_CAST")
        val order = Comparator<Pair<Result, Comparable<*>?>> { (_, a), (_, b) ->
            when {
                a == null && b == null -> 0
                a == null -> 1
                b == null -> -1
                else -> (a as Comparable<Any>).compareTo(b).let { if (sort.descending) -it else it }
            }
        }
        return keyed.sortedWith(order).map { it.first }
    }

    /**
     * A row's value under each [SortKey]. What more than one row reads — the priorities, the per-category and
     * per-kind counts — is computed at most once per [results], and only when a sort asks for it: none of it is
     * read under the default order.
     */
    private class SortValues(
        private val state: SchedulerState,
        private val query: String,
        private val treeOrder: Map<String, Int> = emptyMap(),
        private val involvementOf: Set<String> = emptySet(),
        private val addedOrder: Map<String, Int> = emptyMap(),
        private val arrangedOrder: Map<String, Int> = emptyMap(),
    ) {
        private val parents by lazy { ElementTree.parentIndex(state) }
        private val involvement by lazy {
            val tasks = involvementOf.mapNotNull { key -> key.takeIf { it.startsWith(Kind.Task.name + "/") }?.substringAfter('/')?.let(::TaskId) }
            val rank = HashMap<String, Int>()
            PresenceEvolutions.involvementGroups(state, tasks).forEachIndexed { i, g -> for (id in g) if (id !in rank) rank[id] = i }
            rank
        }
        private val minimumInvolvement by lazy {
            val tasks = involvementOf.mapNotNull { key -> key.takeIf { it.startsWith(Kind.Task.name + "/") }?.substringAfter('/')?.let(::TaskId) }
            val rank = HashMap<String, Int>()
            PresenceEvolutions.involvementGroups(state, tasks, EvolutionTarget.Minimum).forEachIndexed { i, g -> for (id in g) if (id !in rank) rank[id] = i }
            rank
        }
        private val priorities by lazy { SchedulerDomain.absoluteTaskPriorities(state) }
        private val carriers by lazy {
            state.tasks.values.flatMap { it.categoryIds }.groupingBy { it }.eachCount()
        }
        private val placed by lazy { state.panels.groupingBy { it.periodKind }.eachCount() }
        private val alarms by lazy { state.alarms.associateBy { it.id } }
        private val timers by lazy { state.timers.associateBy { it.id } }
        private val chores by lazy { state.chores.associateBy { it.id.ifEmpty { it.title } } }
        private val blocks by lazy { calendarBlocks(state).associateBy { it.id } }
        private val sectionRank by lazy {
            TaskRelationsDomain.Section.entries.associate { relationSectionLabel(it) to it.ordinal }
        }

        fun of(row: Result, key: SortKey): Comparable<*>? =
            when (key) {
                SortKey.Relevance -> matchRank(row.name, query) ?: Int.MAX_VALUE
                SortKey.Name -> row.name.lowercase()
                SortKey.Type -> row.kind.ordinal
                SortKey.CalendarBubble -> CalendarBubbleRank.of(row.kind, (row as? ItemResult)?.id)
                SortKey.CreationFirst -> if (row.kind == Kind.Creation) 0 else 1
                SortKey.TreeOrder -> treeOrder[keyOf(row)]
                SortKey.AddedOrder -> addedOrder[keyOf(row)]
                SortKey.Arranged -> arrangedOrder[keyOf(row)]
                SortKey.CategoryGiven -> keyOf(row).let { key -> categoryGivenOrder(state, key, parents[key].orEmpty()) }
                SortKey.IdFromEnd -> keyOf(row).substringAfter('/').reversed()
                SortKey.TaskPriority -> (row as? TaskResult)?.let { priorities[it.taskId] }
                SortKey.Priority -> keyOf(row).takeIf { ElementTree.isElement(row.kind) }?.let { ElementPriorities.of(state, it) }
                SortKey.TaskPathLength -> (row as? TaskResult)?.takeIf { it.paths.isNotEmpty() }?.shownPath?.size
                SortKey.TaskPathCount -> (row as? TaskResult)?.paths?.size
                // Ascending: what a tree holds first, as the default order has it.
                SortKey.TaskInTree -> (row as? TaskResult)?.let { if (it.inTaskTree) 0 else 1 }
                else -> (row as? ItemResult)?.let { itemValue(it, key) }
            }

        private fun itemValue(row: ItemResult, key: SortKey): Comparable<*>? =
            when (key) {
                SortKey.CategoryTasks -> carriers[CategoryId(row.id)] ?: 0
                SortKey.CategoryRules -> state.categoryById(CategoryId(row.id))?.rules?.size
                SortKey.PeriodsPlaced -> placed[row.id] ?: 0
                SortKey.AlarmTime -> alarms[row.id]?.timeOfDayMinutes
                SortKey.TimerDuration -> timers[row.id]?.durationSeconds
                SortKey.ReminderTime -> chores[row.id]?.timeOfDayMinutes
                SortKey.ReminderCadence -> chores[row.id]?.spanDays
                SortKey.BlockStart -> blocks[row.id]?.startMillis
                SortKey.HistoryDate, SortKey.NotificationDate, SortKey.Date -> dateOf(state, row)
                SortKey.RelationSection -> sectionRank[row.detail.substringBefore(" · ")]
                SortKey.ShortcutChord -> row.detail.substringBefore(" · ").lowercase()
                SortKey.WindowState -> windowStatusOf(row)?.ordinal
                SortKey.WindowId -> row.takeIf { it.kind == Kind.Window }?.let { windowIdOrder(it.id) }
                SortKey.EvolutionInvolvement -> row.takeIf { it.kind == Kind.PresenceEvolution }?.let { involvement[it.id] ?: 2 }
                SortKey.MinimumInvolvement -> row.takeIf { it.kind == Kind.MinimumEvolution }?.let { minimumInvolvement[it.id] ?: 2 }
                else -> null
            }
    }

    /**
     * Whether [result] passes its own kind's [filters]. Another kind's filters do not read it — they keep it out
     * altogether, before this ([Filters.onlyKinds]).
     */
    private fun passes(
        state: SchedulerState,
        result: Result,
        filters: Filters,
        calendar: CalendarBoxes?,
        windowsById: Map<String, WindowEntry> = emptyMap(),
    ): Boolean {
        fun tri(value: Tri, actual: Boolean) = value == Tri.Any || (value == Tri.Yes) == actual
        return when (result) {
            is TaskResult -> {
                val task = state.tasks[result.taskId]
                tri(filters.taskInTree, result.inTaskTree) &&
                    tri(filters.taskTreeRoot, result.taskId in result.treeRoots) &&
                    (filters.taskSchedulable == Tri.Any ||
                        tri(filters.taskSchedulable, SchedulerDomain.isPlaceableTask(state, result.taskId))) &&
                    (filters.taskCategory == null || task?.categoryIds?.contains(filters.taskCategory) == true) &&
                    (calendar == null ||
                        calendar.passes(
                            calendar.ofTask(result.taskId), filters.taskOnCalendar, filters.taskBoxesFrom, filters.taskBoxesUntil,
                            filters.calendarAt,
                        ))
            }
            is ItemResult -> when (result.kind) {
                Kind.Task, Kind.WorkplaceSetup, Kind.Md, Kind.Audio, Kind.Playlist, Kind.PresenceEvolution, Kind.MinimumEvolution, Kind.SearchConfiguration, Kind.Context, Kind.Option, Kind.MenuItem, Kind.Integer, Kind.Action, Kind.Type, Kind.Interval, Kind.IntervalBound -> true
                Kind.Category ->
                    tri(filters.categoryHasRules, state.categoryById(CategoryId(result.id))?.rules?.isNotEmpty() == true)
                Kind.RestrictivePeriod -> when (filters.periodOrigin) {
                    PeriodOrigin.Any -> true
                    PeriodOrigin.BuiltIn -> !PeriodKinds.isUserDefined(result.id)
                    PeriodOrigin.Yours -> PeriodKinds.isUserDefined(result.id)
                } && (filters.periodDrawing == null || state.periodKindConfig.drawing(result.id) == filters.periodDrawing) &&
                    // A task that is gone asks nothing: the filter then reads as off rather than emptying the list.
                    (filters.periodResilienceTask?.let { state.tasks[it] }
                        ?.let { task -> filters.periodResilience.holds(task.resilienceFor(result.id)) } ?: true) &&
                    (calendar == null ||
                    calendar.passes(
                        calendar.ofPeriodKind(result.id), filters.periodOnCalendar, filters.periodBoxesFrom, filters.periodBoxesUntil,
                        filters.calendarAt,
                    ))
                Kind.Alarm -> {
                    val alarm = state.alarms.firstOrNull { it.id == result.id } ?: return true
                    val onOff = when (filters.alarmState) {
                        AlarmState.Any -> true
                        AlarmState.On -> alarm.enabled
                        AlarmState.Off -> !alarm.enabled
                    }
                    onOff && (!filters.isOn(Setting.AlarmDays) || alarm.days.any { it in filters.alarmDays })
                }
                Kind.Timer -> {
                    val timer = state.timers.firstOrNull { it.id == result.id } ?: return true
                    when (filters.timerState) {
                        TimerState.Any -> true
                        TimerState.Idle -> timer.idle
                        TimerState.Running -> timer.running
                        TimerState.Paused -> timer.paused
                    }
                }
                Kind.Chrono -> {
                    val chrono = state.chronos.firstOrNull { it.id == result.id } ?: return true
                    when (filters.chronoState) {
                        TimerState.Any -> true
                        TimerState.Idle -> chrono.idle
                        TimerState.Running -> chrono.running
                        TimerState.Paused -> chrono.paused
                    }
                }
                Kind.Quota -> tri(filters.quotaRepeats, state.quotas.firstOrNull { it.id == result.id }?.repeats == true)
                Kind.Reminder -> {
                    val chore = state.chores.firstOrNull { it.id.ifEmpty { it.title } == result.id } ?: return true
                    when (filters.reminderRepeats) {
                        ReminderRepeats.Any -> true
                        ReminderRepeats.OneOff -> chore.spanDays <= 0.0
                        ReminderRepeats.Repeating -> chore.spanDays > 0.0
                    }
                }
                // The row's name IS the title it was posted under, which is what says where it came from.
                Kind.Notification ->
                    (filters.notificationsSinceMillis == null ||
                        (notificationTimeOf(result.id) ?: Long.MAX_VALUE) >= filters.notificationsSinceMillis) &&
                        (!filters.isOn(Setting.NotificationSourceSetting) || NotificationSource.of(result.name) in filters.notificationSources)
                Kind.HistoryUnit -> {
                    // A set of rules the scheduler engine found: kept by its own filter, and by none of a unit's — it
                    // was made in no window, belongs to no stack, changed no element and is never undone.
                    if (isSchedulerRunId(result.id)) {
                        return tri(filters.historyEngine, true) && filters.historyCategory == null &&
                            filters.historyWindow == null && filters.historyMadeInWindow == null && filters.historyUndone != Tri.Yes &&
                                    !filters.isOn(Setting.HistoryChangedKindsSetting) && filters.historyChangedElement == null &&
                            !filters.isOn(Setting.HistoryWindowChangeSetting)
                    }
                    if (!tri(filters.historyEngine, false)) return false
                    val unit = historyUnitOf(state, result.id) ?: return true
                    (filters.historyCategory == null || result.id.substringBefore('#') == filters.historyCategory.name) &&
                        (filters.historyWindow == null || unit.window == filters.historyWindow) &&
                        (filters.historyMadeInWindow == null || madeInWindow(unit) == filters.historyMadeInWindow) &&
                        tri(filters.historyUndone, unit.undone) &&
                        historyChangeMatches(unit.delta.changedElements, filters) &&
                        (!filters.isOn(Setting.HistoryWindowChangeSetting) || unit.delta.windowChanges.any { it in filters.windowChanges })
                }
                Kind.TaskRelation ->
                    filters.relationSection == null ||
                        result.detail.substringBefore(" · ") == relationSectionLabel(filters.relationSection)
                Kind.Shortcut -> {
                    val shortcut = GlobalShortcut.entries.firstOrNull { it.name == result.id } ?: return true
                    val binding = state.shortcutBindings[shortcut] ?: shortcut.defaultBinding
                    tri(filters.shortcutRebound, binding != shortcut.defaultBinding)
                }
                Kind.Window ->
                    (filters.windowStatus == null || windowStatusOf(result) == filters.windowStatus) &&
                        (filters.windowDevice == null ||
                            (filters.windowDevice == WindowDevice.OtherDevices) == result.id.startsWith(WindowEntry.DEVICE_PREFIX)) &&
                        (!filters.isOn(Setting.WindowListedKindsSetting) ||
                            windowsById[result.id]?.listedKinds.orEmpty().any { it in filters.windowListedKinds })
                // [Filters.blocksOf] is asked of the whole list at once ([results]).
                // The logs' filters are asked as their rows are made ([claudeResults]).
                Kind.Creation, Kind.AppSetting, Kind.Calendar, Kind.CalendarBlock, Kind.ClaudePrompt, Kind.ClaudeAnswer,
                Kind.ClaudeReasoning -> true
            }
        }
    }

    /**
     * The app's settings the Search window lists ([Kind.AppSetting]) — each one an element whose actions are its
     * controls. Named by [name] in a row's id, so a new one is one more entry here.
     */
    enum class AppSettingEntry(val title: String, val mode: LineMode? = null) {
        /** How loud the app's own sounds are: [SchedulerState.soundVolume], the "Global volume" action's slider. */
        Sound("Sound setting"),
        /**
         * User rule 2026-10-08: the app's voice and its notifications, each a switch — the two the lateral menu holds
         * by default. The menu is the user's to empty, so they are elements too: found here, switched here, and put
         * back in the menu from here ([SchedulerState.notificationVoiceEnabled], [SchedulerState.notificationsEnabled]).
         */
        Voice("Voice"),
        Notifications("Notifications"),
        /** User rule 2026-10-18: where Claude Code's logs are read from ([ClaudeLogCatalog.directory]), this device's. */
        ClaudeLogs("Claude Code logs"),
        /** User rule 2026-10-18: every sound of the app off on this device ([SchedulerState.soundMuted]). */
        Mute("Mute all sound"),
        /** User rule 2026-11-01: how loud Claude Code's own sounds are, this device's. */
        ClaudeSounds("Claude Code sounds"),
        // User rule 2026-11-04: *"Every button that can appear in the left-side menu are links to actions that can be found
        // in the action section of the Search window."* Each control of the menu is a setting here, with ONE action, its
        // control ([APP_SETTING_CONTROL_ACTIONS]); the menu's item and that action are drawn by the same code.
        LookAwayNow("Look away now"),
        SwitchTask("Switch task"),
        SleepWork("Sleep / Work"),
        Away("Ping this time"),
        Online("Online"),
        AutoSchedule("Auto schedule"),
        Reminders("Reminders"),
        ScreenBreaks("Eye breaks"),
        CalendarDisplay("Calendar display"),
        PlanTimeLimit("Allocated resources (q)"),
        MinimumTimeWeight("Minimum time weight"),
        /** The user's rules in the formal syntax (`UserRules`). */
        UserRules("Rules"),
        /** The generated script in force on this device ([GeneratedScript]), which the user may edit. */
        GeneratedScript("Generated script"),
        SupabaseUsage("Supabase free tier"),
        MemoryLimits("Memory limits"),
        Server("Server"),
        /** docs/general/window_row.md § *caller*: whether pop-ups keep away from the bottom right, on this device. */
        PopupsFarFromBottomRight("Pop-ups far from the bottom right"),
        /** User 2027-01-01: the app closed two minutes before a "sleep" block ([Bedtime], [SchedulerState.bedtimeDevices]). */
        Bedtime("Close the app at sleep time"),
        /**
         * User rule 2026-11-25 (*"the search window is the only window of the app"*): the default sub-tree — the
         * template every new task is given ([SchedulerState.defaultSubtree]) — whose window is its two actions now:
         * whether it is applied ([AddedAction.DefaultSubtreeApplied]) and the template tree itself
         * ([AddedAction.DefaultSubtreeTree]).
         */
        DefaultSubtree("Default sub-tree"),
        // The user's modes (`docs/scheduler/default constraints and optimization goals.md`), each a switch.
        ModeIntensiveWhenScreenOn("Mode \"high eye-strain when screen on\"", LineMode.IntensiveWhenScreenOn),
        ModeReadingABook("Mode \"reading a book\"", LineMode.ReadingABook),
        ModeLessIntensiveWhenScreenOn("Mode \"light eye-strain when screen on\"", LineMode.LessIntensiveWhenScreenOn),
        ModeLessIntensive("Mode \"light eye-strain\"", LineMode.LessIntensive),
        ModeInactivity("Mode \"inactivity\"", LineMode.Inactivity),
    }

    /**
     * The settings whose one action is a control of the lateral menu, drawn by the menu's own code (user rule 2026-11-04):
     * listed in the action section only where their setting is added.
     */
    val APP_SETTING_CONTROL_ACTIONS: Map<AddedAction, AppSettingEntry> by lazy {
        mapOf(
            AddedAction.LookAwayNowControl to AppSettingEntry.LookAwayNow,
            AddedAction.SwitchTaskControl to AppSettingEntry.SwitchTask,
            AddedAction.SleepWorkControl to AppSettingEntry.SleepWork,
            AddedAction.AwayControl to AppSettingEntry.Away,
            AddedAction.OnlineControl to AppSettingEntry.Online,
            AddedAction.AutoScheduleControl to AppSettingEntry.AutoSchedule,
            AddedAction.RemindersControl to AppSettingEntry.Reminders,
            AddedAction.ScreenBreaksControl to AppSettingEntry.ScreenBreaks,
            AddedAction.CalendarDisplayControl to AppSettingEntry.CalendarDisplay,
            AddedAction.PlanTimeLimitControl to AppSettingEntry.PlanTimeLimit,
            AddedAction.MinimumTimeWeightControl to AppSettingEntry.MinimumTimeWeight,
            AddedAction.UserRulesControl to AppSettingEntry.UserRules,
            AddedAction.GeneratedScriptControl to AppSettingEntry.GeneratedScript,
            AddedAction.SupabaseUsageControl to AppSettingEntry.SupabaseUsage,
            AddedAction.MemoryLimitsControl to AppSettingEntry.MemoryLimits,
            AddedAction.ServerControl to AppSettingEntry.Server,
            AddedAction.PopupsFarFromBottomRightControl to AppSettingEntry.PopupsFarFromBottomRight,
            AddedAction.BedtimeControl to AppSettingEntry.Bedtime,
            AddedAction.ModeIntensiveWhenScreenOnControl to AppSettingEntry.ModeIntensiveWhenScreenOn,
            AddedAction.ModeReadingABookControl to AppSettingEntry.ModeReadingABook,
            AddedAction.ModeLessIntensiveWhenScreenOnControl to AppSettingEntry.ModeLessIntensiveWhenScreenOn,
            AddedAction.ModeLessIntensiveControl to AppSettingEntry.ModeLessIntensive,
            AddedAction.ModeInactivityControl to AppSettingEntry.ModeInactivity,
            AddedAction.DefaultSubtreeApplied to AppSettingEntry.DefaultSubtree,
            AddedAction.DefaultSubtreeTree to AppSettingEntry.DefaultSubtree,
        )
    }

    /** What an [AppSettingEntry]'s row says beside its name: where the setting stands. */
    private fun appSettingDetail(state: SchedulerState, setting: AppSettingEntry, claudeLogs: ClaudeLogCatalog): String =
        when (setting) {
            AppSettingEntry.LookAwayNow -> "starts the look-away break now"
            AppSettingEntry.SwitchTask -> "the task the line is on"
            AppSettingEntry.SleepWork -> "sleeping or working"
            AppSettingEntry.Away -> "ping this time"
            AppSettingEntry.Online -> "online or working offline, and the account"
            AppSettingEntry.AutoSchedule -> if (state.automaticSchedule) "on" else "off"
            AppSettingEntry.Reminders -> if (state.showReminders) "shown" else "hidden"
            AppSettingEntry.ScreenBreaks -> if (state.showScreenBreaks) "shown" else "hidden"
            AppSettingEntry.CalendarDisplay -> "how the calendar is drawn"
            AppSettingEntry.PlanTimeLimit -> "how much the scheduler searches: 0 the fastest run, 1 the best plan the pace allows"
            AppSettingEntry.MinimumTimeWeight -> "the minimum times' weight in the score"
            AppSettingEntry.UserRules -> state.userRules.lines().count { it.isNotBlank() }.let { if (it == 0) "none" else "$it lines" }
            AppSettingEntry.GeneratedScript ->
                when (state.script.by) {
                    GeneratedScript.By.Start -> "none found yet"
                    GeneratedScript.By.User -> "edited by you"
                    else -> "found by the scheduler"
                }
            AppSettingEntry.SupabaseUsage -> "the server's usage, read on Refresh"
            AppSettingEntry.MemoryLimits -> "the project database's and this device's"
            AppSettingEntry.Server -> "the Supabase project this device syncs with"
            AppSettingEntry.PopupsFarFromBottomRight -> if (state.popupsFarFromBottomRight) "on" else "off"
            AppSettingEntry.Bedtime -> state.bedtimeDevices.label.lowercase()
            AppSettingEntry.DefaultSubtree -> if (state.defaultSubtreeEnabled) "applied to every new task" else "not applied"
            AppSettingEntry.ClaudeLogs -> claudeLogs.directory.ifBlank { "no directory" }
            AppSettingEntry.Mute -> if (state.soundMuted) "muted on this device" else "sound on"
            AppSettingEntry.ClaudeSounds -> "how loud Claude Code is on this device"
            AppSettingEntry.Sound -> "volume " + volumePercent(state.soundVolume) + " %"
            AppSettingEntry.Voice -> if (state.notificationVoiceEnabled) "on" else "off"
            AppSettingEntry.Notifications -> if (state.notificationsEnabled) "on" else "off"
            AppSettingEntry.ModeIntensiveWhenScreenOn, AppSettingEntry.ModeReadingABook, AppSettingEntry.ModeLessIntensiveWhenScreenOn,
            AppSettingEntry.ModeLessIntensive, AppSettingEntry.ModeInactivity,
            -> if (setting.mode?.let { LineModes.isOn(state.modeSwitches, it) } == true) "on" else "off"
        }

    /** A volume in `0..1` as a whole percentage. */
    fun volumePercent(volume: Double): Int = kotlin.math.round(volume.coerceIn(0.0, 1.0) * 100).toInt()

    /** Whether the app setting [setting] is among the [added] elements — what enables its actions. */
    fun appSettingAdded(added: List<Result>, setting: AppSettingEntry): Boolean =
        added.any { it is ItemResult && it.kind == Kind.AppSetting && it.id == setting.name }

    /**
     * The calendar's boxes, gathered once per [results] and only when a calendar filter is on: a task's are
     * [SchedulerDomain.calendarBoxesOfTask]'s, a restrictive period kind's are the panels of that kind
     * ([TaskPanel.restrictiveKind], the one reading of a panel's kind).
     */
    /**
     * Whether [box] touches the window `[from, until]` of the calendar: it is still running at [from] (ends after it)
     * and has started by [until] — a null bound asks nothing on its side. With both bounds the same instant: the box
     * that instant is in.
     */
    fun boxInWindow(box: TaskTimeRange, from: Long?, until: Long?): Boolean =
        (from == null || box.endEpochMillis > from) && (until == null || box.startEpochMillis <= until)

    private class CalendarBoxes(private val state: SchedulerState, private val timeZone: TimeZone, filters: Filters) {
        // A block that repeats is where the windows asked for look, however far from the now line; without an end, as far as [REACH_MILLIS].
        private val panels by lazy {
            val windows = listOf(filters.taskBoxesFrom to filters.taskBoxesUntil, filters.periodBoxesFrom to filters.periodBoxesUntil).filter { (from, until) -> from != null || until != null }
            if (windows.isEmpty()) state.panels
            else windows.map { (from, until) -> (from ?: (until!! - REACH_MILLIS)) to (until ?: (from!! + REACH_MILLIS)) }.let { asked ->
                // (the bound is an instant a box can begin at)
                PanelRepeats.expand(state, asked.minOf { it.first }, asked.maxOf { it.second } + 1, timeZone)
            }
        }
        private val byTask by lazy { SchedulerDomain.calendarBoxesByTask(state, panels) }
        private val byPeriodKind by lazy {
            panels.filter { it.isRestrictivePeriod }
                .groupBy({ it.restrictiveKind }) { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        }

        fun ofTask(taskId: TaskId): List<TaskTimeRange> = byTask[taskId].orEmpty()

        fun ofPeriodKind(kind: String): List<TaskTimeRange> = byPeriodKind[kind].orEmpty()

        /**
         * Whether [boxes] pass the three calendar filters: on the calendar at all, and — user rule 2026-10-11 —
         * **a box touching the window `[from, until]`** ([boxInWindow]).
         *
         * [vouchedAt] is the instant the "is on the calendar at" filter keeps rows for, when it is on: a row it has
         * kept IS on the timeline there, so where that instant lies in the window the row has a box in it — also
         * where the box is one the calendar derives and the state holds no panel for (a layer band, the idle time, a
         * screen break), which [boxes] cannot show. Without this the calendar's "edit…", which sets both bounds to the
         * right-click, would drop exactly those rows.
         */
        fun passes(boxes: List<TaskTimeRange>, onCalendar: Tri, from: Long?, until: Long?, vouchedAt: Long? = null): Boolean {
            if (onCalendar != Tri.Any && (onCalendar == Tri.Yes) != boxes.isNotEmpty()) return false
            if (from == null && until == null) return true
            if (vouchedAt != null && (from == null || from <= vouchedAt) && (until == null || vouchedAt <= until)) return true
            return boxes.any { boxInWindow(it, from, until) }
        }

        private companion object {
            const val REACH_MILLIS = 366L * 24L * 60L * 60L * 1000L
        }
    }

    /**
     * One row per window TYPE: its title, and where the type stands — open if any window of it is on screen,
     * minimized if every one is reduced, not open when none is.
     */
    private fun windowTypeRows(windows: List<WindowEntry>): List<ItemResult> =
        windows.groupBy { it.type }.map { (type, ofType) ->
            val real = ofType.filterNot { it.placeholder }.map { it.status }
            val status =
                when {
                    WindowStatus.Open in real -> WindowStatus.Open
                    WindowStatus.Minimized in real -> WindowStatus.Minimized
                    else -> WindowStatus.NotOpen
                }
            ItemResult(Kind.Window, WindowEntry.TYPE_PREFIX + type, ofType.first().typeTitle, status.label)
        }

    /**
     * User rule 2026-12-16: **the windows the account's other devices have open**, as each published them
     * ([org.example.project.scheduler.domain.DeviceWindow]) — one row each, after this device's own: its frame id as its
     * name, where it stands, the device, its place and size, and a Search window's configuration in one line. Shown, never
     * applied here ([WindowEntry.DEVICE_PREFIX]).
     */
    internal fun peerWindowRows(state: SchedulerState): List<ItemResult> {
        val me = SchedulerState.deviceIdTag()
        val peers = org.example.project.scheduler.domain.DeviceWindows.peersOf(state.deviceWindows, me)
        if (peers.isEmpty()) return emptyList()
        return peers.flatMap { (device, rows) ->
            val label = org.example.project.scheduler.domain.DeviceWindows.deviceLabel(rows, device)
            rows.filter { it.visible && it.window != org.example.project.scheduler.domain.DeviceWindows.DEVICE_ROW }
                .sortedBy { windowIdOrder(it.window) }
                .map { row -> ItemResult(Kind.Window, WindowEntry.DEVICE_PREFIX + row.id, peerWindowTitle(row.window), peerWindowDetail(row, label)) }
        }
    }

    /** A frame id as a row's name: `Search#2` is "Search (2)". */
    private fun peerWindowTitle(frameId: String): String {
        val number = frameId.substringAfter('#', "")
        return if (number.isEmpty()) frameId else frameId.substringBefore('#') + " (" + number + ")"
    }

    private fun peerWindowDetail(row: org.example.project.scheduler.domain.DeviceWindow, device: String): String =
        buildList {
            add(if (row.minimized) WindowStatus.Minimized.label else WindowStatus.Open.label)
            add("on $device")
            val filled = listOfNotNull("full width".takeIf { row.fillWidth }, "full height".takeIf { row.fillHeight })
            add(
                "at " + row.x.toInt() + ", " + row.y.toInt() +
                    (if (row.width > 0f && row.height > 0f) ", " + row.width.toInt() + "×" + row.height.toInt() else "") +
                    (if (filled.isEmpty()) "" else " (" + filled.joinToString(", ") + ")"),
            )
            row.config?.takeIf { row.window.substringBefore('#') == "Search" }
                ?.let { text -> runCatching { Config.decode(text) }.getOrNull() }
                ?.let { add(windowConfigurationSummary(it)) }
        }.joinToString(" · ")

    private fun creationDetail(kind: Kind): String =
        when (kind) {
            Kind.Window -> "a Search window of the window types"
            Kind.Shortcut -> "a chord for a window"
            else -> "added to this window's list"
        }

    /** A [Kind.Window] row's status, read back off its detail — the one thing the detail says. */
    private fun windowStatusOf(row: ItemResult): WindowStatus? =
        row.detail.substringBefore(" · ").let { status -> WindowStatus.entries.firstOrNull { it.label == status } }

    /**
     * A window id in the order "sort by id" gives: its type, then its number (`Search` is 1, `Search#10` after
     * `Search#9`), then whatever follows. Zero-padded so the text compares as the numbers do.
     */
    fun windowIdOrder(id: String): String {
        val base = id.substringBefore('#')
        val number = id.substringAfter('#', "1").substringBefore('#').toIntOrNull() ?: 0
        return base + "\u0000" + number.toString().padStart(10, '0') + "\u0000" + id
    }

    /**
     * User rule 2026-11-22: **what a Search window's configuration says, in one line** — the types it lists, its search
     * text, the filters that are on — the detail of its [Kind.Window] row ("Where to search › Description" reads it), and
     * what tells two closed Search windows apart.
     */
    fun windowConfigurationSummary(config: Config): String =
        buildList {
            add(Kind.entries.filter { it in config.kinds }.joinToString(", ") { it.label }.ifEmpty { "no type" })
            if (config.query.isNotBlank()) add("\"" + config.query + "\"")
            val on = Setting.entries.filter { config.filters.isOn(it) && it !in CLAUDE_SETTING_ECHOES }.map { it.label }.distinct()
            if (on.isNotEmpty()) add("filters: " + on.joinToString(", "))
        }.joinToString(" · ")

    /** A quota's amount (or a factor) with no trailing zeros — `40`, `2.5`. */
    fun formatQuotaNumber(value: Double): String {
        val rounded = kotlin.math.round(value * 1000.0) / 1000.0
        return if (rounded == kotlin.math.floor(rounded) && kotlin.math.abs(rounded) < 1e15) rounded.toLong().toString() else rounded.toString()
    }

    /** The id of a task relation's row: its two task ids. */
    fun relationId(key: TaskRelationKey): String = key.taskId.value + "|" + key.relativeTo.value

    /** The pair a [Kind.TaskRelation] row's id names ([relationId]); null for an id of no pair. */
    fun relationKeyOf(id: String): TaskRelationKey? {
        val task = id.substringBefore('|', "").ifEmpty { return null }
        val target = id.substringAfter('|', "").ifEmpty { return null }
        return TaskRelationKey(TaskId(task), TaskId(target))
    }

    /**
     * A [Kind.HistoryUnit] row's id: its stack, its device and its number among that device's units of the stack
     * (`Main#<device>#<seq>`) — the unit's identity across devices, which never moves. It was the unit's INDEX in its
     * stack until 2026-10-03, and a full stack evicts from the front: every new unit (adding an element to a Search
     * window is one) shifted every index by one, so double-clicking the same row added it again under a new key, and
     * the old key named another unit.
     */
    fun historyUnitId(category: HistoryCategory, unit: HistoryUnit): String =
        category.name + "#" + unit.deviceId + "#" + unit.deviceSeq

    /**
     * User rule 2026-11-22: **the one window [unit] was made in**, by the frame id its [Kind.Window] row has (`Search#3`) —
     * null for a unit of another device (a window is the device's), one made in no window, or one written before units
     * named their window.
     */
    fun madeInWindow(unit: HistoryUnit): String? {
        if (!unit.ownedBy(org.example.project.scheduler.state.SchedulerReducer.deviceId())) return null
        return unit.window?.let { org.example.project.ui.WindowIds.frameIdOf(it, unit.instance) }
    }

    /** The history unit a [Kind.HistoryUnit] row's id names, or null — an index-shaped id of an older build names none. */
    fun historyUnitOf(state: SchedulerState, id: String): HistoryUnit? =
        historyUnitPlace(state, id)?.let { (category, index) -> state.histories.forCategory(category).units[index] }

    /** Where the unit [id] names sits now: its stack, and its index in it. */
    fun historyUnitPlace(state: SchedulerState, id: String): Pair<HistoryCategory, Int>? {
        val category = HistoryCategory.entries.firstOrNull { it.name == id.substringBefore('#') } ?: return null
        val rest = id.substringAfter('#')
        if ('#' !in rest) return null // an index-shaped id of an older build: it names no unit any more
        // One map per histories value, not a scan per row: the filters and the sort ask this for every row.
        val cached = unitPlaces
        val places =
            if (cached != null && cached.first === state.histories) cached.second
            else buildMap {
                for (c in HistoryCategory.entries) {
                    state.histories.forCategory(c).units.forEachIndexed { index, unit -> put(historyUnitId(c, unit), c to index) }
                }
            }.also { unitPlaces = state.histories to it }
        return places[id]?.takeIf { it.first == category }
    }

    /** A history unit's added-element key in the index shape of builds before 2026-10-03 (`HistoryUnit/Main#12`). */
    internal fun isLegacyHistoryUnitKey(key: String): Boolean =
        key.startsWith(Kind.HistoryUnit.name + "/") && key.count { it == '#' } == 1

    /** [historyUnitPlace]'s map, for the one histories value it was built from (replaced whole, never mutated). */
    private var unitPlaces: Pair<org.example.project.scheduler.state.SchedulerHistories, Map<String, Pair<HistoryCategory, Int>>>? = null

    fun relationSectionLabel(section: TaskRelationsDomain.Section): String =
        when (section) {
            TaskRelationsDomain.Section.Kept -> "kept"
            TaskRelationsDomain.Section.Edited -> "edited"
            TaskRelationsDomain.Section.Opened -> "opened"
            TaskRelationsDomain.Section.Broken -> "broken"
        }

    private fun brokenLabel(reason: TaskRelationsDomain.Break): String =
        when (reason) {
            TaskRelationsDomain.Break.TaskGone -> "the task is gone"
            TaskRelationsDomain.Break.TargetGone -> "the target is gone"
            TaskRelationsDomain.Break.Moved -> "no longer under it"
        }

    private fun dateTime(millis: Long, timeZone: TimeZone): String {
        val t = Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZone)
        fun two(n: Int) = n.toString().padStart(2, '0')
        return "${t.year}-${two(t.month.number)}-${two(t.day)} ${two(t.hour)}:${two(t.minute)}"
    }

    /**
     * The kinds of element a History Unit can change ([org.example.project.scheduler.state.changedElements]) — what the
     * "Changed element types" check boxes offer, in the drop-down's order.
     */
    val HISTORY_CHANGED_KINDS: List<Kind> =
        listOf(
            Kind.Task, Kind.Category, Kind.RestrictivePeriod, Kind.Alarm, Kind.Timer, Kind.Chrono, Kind.Quota, Kind.Reminder,
            Kind.Shortcut, Kind.Window, Kind.WorkplaceSetup, Kind.Md, Kind.Audio, Kind.Playlist, Kind.PresenceEvolution, Kind.MinimumEvolution,
        )

    /** Whether a unit that changed [changed] passes the two "changed" filters: one of the checked kinds, the one element. */
    internal fun historyChangeMatches(changed: Set<ChangedElement>, filters: Filters): Boolean =
        (!filters.isOn(Setting.HistoryChangedKindsSetting) || changed.any { it.kind in filters.historyChangedKinds }) &&
            (filters.historyChangedElement == null || changed.any { it.key == filters.historyChangedElement })

    /** One identity row of the "Changed element" field: the element's Search key, and what the row reads. */
    data class ElementMenuRow(val key: String, val label: String)

    /** The "Changed element" field's two menus: the elements whose title (or id) IS what is typed, and the title suggestions. */
    data class ElementMenus(val identity: List<ElementMenuRow>, val titles: List<String>)

    /**
     * The "Changed element" field's menus for [text] — the ones a task cell shows, for every kind [kinds] checks (all of
     * [HISTORY_CHANGED_KINDS] when none is). Each kind answers with the readings its own fields use: a task with the
     * cell's id menu and title suggestions ([SchedulerDomain.taskIdentityMenuEntries], [SchedulerDomain.titleSuggestions]),
     * a reminder with the reminder editors' ([SchedulerDomain.reminderMenuEntries],
     * [SchedulerDomain.reminderTitleSuggestions]), and every other kind with the Search window's own rows of it
     * ([itemResults]): the rows whose name or id IS the text, and the names that contain it. The identity rows carry the
     * element's kind and id, since one menu lists several kinds. Titles are ordered as the cell orders them.
     */
    fun changedElementMenus(
        state: SchedulerState,
        kinds: Set<Kind>,
        text: String,
        windows: List<WindowEntry> = emptyList(),
    ): ElementMenus {
        val q = text.trim()
        val identity = ArrayList<ElementMenuRow>()
        val titles = ArrayList<String>()
        for (kind in HISTORY_CHANGED_KINDS.filter { kinds.isEmpty() || it in kinds }) {
            when (kind) {
                Kind.Task -> {
                    SchedulerDomain.taskIdentityMenuEntries(state, q).forEach { entry ->
                        entry.taskId?.let { identity += ElementMenuRow(taskKey(it), kind.label + ": " + entry.label + "  ·  " + it.value) }
                    }
                    titles += SchedulerDomain.titleSuggestions(state, text)
                }
                Kind.Reminder -> {
                    SchedulerDomain.reminderMenuEntries(state, q).forEach { entry ->
                        identity += ElementMenuRow(kind.name + "/" + entry.id, kind.label + ": " + entry.title + "  ·  " + entry.id)
                    }
                    titles += SchedulerDomain.reminderTitleSuggestions(state, text)
                }
                else -> {
                    val rows = itemResults(state, kind, "", windows = windows)
                    rows.filter { q.isNotEmpty() && (it.name.equals(q, ignoreCase = true) || it.id.equals(q, ignoreCase = true)) }
                        .forEach { identity += ElementMenuRow(keyOf(it), kind.label + ": " + it.name + "  ·  " + it.id) }
                    titles += rows.map { it.name }.filter { it.isNotBlank() && it != text && (q.isEmpty() || it.contains(q, ignoreCase = true)) }
                }
            }
        }
        val ordered = titles.distinct().sortedWith(compareByDescending<String> { SchedulerDomain.titleSimilarity(it, q) }.thenBy { it })
        return ElementMenus(identity, ordered)
    }

    /** What the "Changed element" field shows for the element [key] names: its name now, else the key itself. */
    fun changedElementTitle(state: SchedulerState, key: String, windows: List<WindowEntry> = emptyList()): String =
        resolve(state, listOf(key), windows = windows).firstOrNull()?.name ?: key

    /**
     * User rule 2026-11-16, "Where to search": **whether [text] answers the bar's [query]** — the one reading of a bar
     * against one part of a row ([fieldsMatch]): with a filter of the bar on, as [matchesWith] reads a name; else every
     * term of it, case aside, as one bar among several is read ([barMatches]).
     */
    fun textAnswers(text: String, query: String, match: TaskTreeSearch.Options): Boolean =
        if (match != TaskTreeSearch.Options()) TaskTreeSearch.ranges(text, matchPhrase(query, match), match).isNotEmpty()
        else ClaudeLogSearch.rawTerms(query).all { text.contains(it, ignoreCase = true) }

    /**
     * The texts of [row] the bars are matched against, by the parts [fields] checks ([SearchField]): its id (its key
     * without its kind), its name (a log entry's whole text), its description, its buttons.
     */
    fun searchTexts(
        row: Result,
        fields: Set<SearchField>,
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        facts: (Result) -> List<Pair<String, String>> = { emptyList() },
    ): List<String> =
        buildList {
            if (SearchField.Id in fields) add(keyOf(row).substringAfter('/'))
            if (SearchField.Name in fields) {
                val entry = (row as? ItemResult)?.takeIf { it.kind in CLAUDE_KINDS }?.let { claudeLogs.find(it.id)?.second }
                add(entry?.text ?: row.name)
            }
            if (SearchField.Description in fields) descriptionOf(row)?.let(::add)
            if (SearchField.Buttons in fields) addAll(buttonLabelsOf(row))
            if (SearchField.Facts in fields) facts(row).forEach { (label, value) -> add("$label: $value") }
        }

    /**
     * User rule 2026-11-16 (*"where to search: id, name, description (the description of a search configuration is
     * displayed in an info bubble when hovering over it), buttons, children"*): **whether [row] answers the bar
     * [query]** by the parts [filters] checks of it ([Filters.searchIn]) or of its children [Filters.childDistance]
     * levels below it ([Filters.searchChildren], [Filters.childSearchIn]). [children] gives the rows at that distance.
     * A blank bar answers everything.
     */
    fun fieldsMatch(
        row: Result,
        query: String,
        filters: Filters,
        children: (Result) -> List<Result>,
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        facts: (Result) -> List<Pair<String, String>> = { emptyList() },
    ): Boolean {
        if (query.isBlank()) return true
        val match = filters.queryOptions
        if (textsAnswer(searchTexts(row, filters.searchIn, claudeLogs, facts), query, match)) return true
        if (!filters.searchChildren) return false
        return children(row).any { child -> textsAnswer(searchTexts(child, filters.childSearchIn, claudeLogs, facts), query, match) }
    }

    /**
     * User 2026-11-28 (a new user types *"checked on sunday"*: "Checked on" is the name, Su a button): **whether the parts
     * [texts] of one row answer [query]** — each of its words or "quoted phrases" found in one of them, wherever. Match
     * case, whole word or a regular expression read one part at a time, as one phrase ([textAnswers]).
     */
    fun textsAnswer(texts: List<String>, query: String, match: TaskTreeSearch.Options): Boolean =
        if (match != TaskTreeSearch.Options()) texts.any { textAnswers(it, query, match) }
        else ClaudeLogSearch.rawTerms(query).all { term -> texts.any { it.contains(term, ignoreCase = true) } }

    /**
     * What stands [distance] levels below [start] ([below] gives one level), each once, by [key]: exactly that level;
     * [CHILD_DISTANCE_ANY], every level below, down to the bottom.
     */
    fun <T> rowsBelow(start: List<T>, distance: Int, key: (T) -> String, below: (T) -> List<T>): List<T> {
        if (distance != CHILD_DISTANCE_ANY) {
            var level = start
            repeat(distance.coerceAtLeast(1)) { level = level.flatMap(below).distinctBy(key) }
            return level
        }
        val seen = start.mapTo(HashSet(), key)
        val out = ArrayList<T>()
        var level = start
        while (level.isNotEmpty()) {
            level = level.flatMap(below).filter { seen.add(key(it)) }
            out += level
        }
        return out
    }

    /**
     * User rule 2026-11-16: **the search configurations a configurations tree lays out**, as a Search window lists them
     * ([results]' `configurationRows`): its [rows] at one level, and what the row of id [childrenOf] holds.
     */
    class ConfigurationRows(
        val rows: List<Result>,
        val childrenOf: (String) -> List<Result>,
        /** User 2026-12-18: the parents an element key has in this tree, read by the parent filters as [ElementTree]'s are. */
        val parentsOf: (String) -> Set<String> = { emptySet() },
        /** Every row, those under these parent keys first in their order and drawn as they stand there ([ConfigurationTreeRows.of]). */
        val rowsUnder: (Set<String>) -> List<Result> = { rows },
    )

    /**
     * The description of [row], as its info bubble says it; null where it has none. A search configuration's is its
     * [configurationDescription].
     */
    fun descriptionOf(row: Result): String? {
        val item = row as? ItemResult ?: return null
        return when (item.kind) {
            Kind.SearchConfiguration -> configurationDescription(item.id)
            // User rule 2026-11-22: a window's description is its search configuration ([windowConfigurationSummary]).
            Kind.Window -> item.detail.substringAfter(" · ", "").ifEmpty { null }
            else -> null
        }
    }

    /**
     * User rule 2026-11-16 ("Where to search › Buttons"): **the labels of what can be pressed on [row]** — a search
     * configuration's control ([settingButtonLabels]); any other element's actions, those the actions section offers
     * for its type ([AddedAction.section]).
     */
    fun buttonLabelsOf(row: Result): List<String> {
        settingOf(row)?.let { return settingButtonLabels(it) }
        if (row.kind == Kind.SearchConfiguration) return emptyList()
        return AddedAction.entries.filter { it.section == row.kind && it !in RETIRED_ACTIONS && it !in PART_ACTIONS }.map { it.label }
    }

    /** The labels on [setting]'s control, as the configurations tree draws it ([buttonLabelsOf]); none for a switch. */
    fun settingButtonLabels(setting: Setting): List<String> {
        fun <T> labels(entries: List<T>, label: (T) -> String) = entries.map(label)
        return when (setting) {
            Setting.TaskInTree -> labels(Tri.entries, ::taskInTreeLabel)
            Setting.TaskTreeRoot, Setting.TaskSchedulable, Setting.HasCategory, Setting.TaskOnCalendar, Setting.CategoryHasRules,
            Setting.PeriodOnCalendar, Setting.QuotaRepeatsSetting, Setting.HistoryUndoneSetting,
            Setting.ShortcutReboundSetting,
            -> labels(Tri.entries) { it.label }
            Setting.PeriodOriginSetting -> labels(PeriodOrigin.entries) { it.label }
            Setting.PeriodResilienceSetting -> labels(ResilienceLevel.entries) { it.label }
            Setting.AlarmStateSetting -> labels(AlarmState.entries) { it.label }
            Setting.TimerStateSetting, Setting.ChronoStateSetting -> labels(TimerState.entries) { it.label }
            Setting.ReminderRepeatsSetting -> labels(ReminderRepeats.entries) { it.label }
            Setting.WindowDuplicatesSetting -> labels(WindowDuplicates.entries) { it.label }
            Setting.ChildDistance -> listOf("any", "1", "2", "3", "4", "5")
            // Each chip as drawn ("Su") and as said ("sunday"), so a bar finds it by the day's whole name (user 2026-11-28).
            Setting.AlarmDays, Setting.DatedOnDays, Setting.CheckedOnDays ->
                DayOfWeek.entries.sortedBy { it.isoDayNumber }.flatMap { listOf(it.name.take(2).lowercase().replaceFirstChar(Char::uppercase), it.name.lowercase()) } +
                    "any day"
            Setting.TaskBoxesFrom, Setting.TaskBoxesUntil, Setting.PeriodBoxesFrom, Setting.PeriodBoxesUntil -> listOf("any", "Pick", "Now")
            Setting.DatedFrom, Setting.ChangedFrom -> DatedRange.entries.map { it.label }
            Setting.CalendarAdd, Setting.CalendarAt -> listOf("Now")
            // The text's choices as drawn, then each box by its place ("5th letter"), so a bar finds it by the request's words.
            Setting.RowsListed -> ROWS_LISTED_OPTIONS.map(::rowsListedOfLabel) + listOf("from", "to", "how many rows", "number of rows", "down arrow", "▾")
            Setting.ArrowCategory -> listOf("down arrow", "▾", "category")
            Setting.RowText -> listOf("row", "text", "left", "label")
            Setting.LettersAt -> LETTERS_IN_OPTIONS.map(::lettersInLabel) + (1..LETTER_PLACES).map { "${ordinal(it)} letter" } + "starts with"
            // Each box of the drop-down, so a bar finds it by the request's words ("window opened", "closed").
            Setting.HistoryWindowChangeSetting -> labels(WindowChange.entries) { it.label }
            // Every method it offers ("date", "time"), so "sort by date" finds the sorts that can (user 2026-11-28).
            Setting.SortResults -> listOf("Default") + sortMethodsOffered(null).map { it.label }
            Setting.SearchBars -> listOf("Add a search bar")
            // Its choices and the windows' check boxes, so the bar finds it by "any window", "tab", "pop-up", "hidden".
            Setting.AddedIn -> listOf("this window", "any window") + AddedWindowTrait.entries.map { it.label }
            Setting.ActionsOf -> listOf("this window")
            Setting.MenuOf -> listOf("this page", "left-side menu", "menu")
            Setting.OptionsOf -> listOf("drop-down", "entries", "field", "caller")
            Setting.Pickable -> listOf("pick", "picker", "eligible")
            Setting.PinnedRows -> listOf("search bar", "pinned", "top")
            Setting.PinWhen -> listOf("pin", "pinned", "condition", "action row")
            Setting.BarInEditMode -> listOf("focus", "caret", "type", "open")
            Setting.CheckBoxes -> listOf("check box", "check boxes", "tick", "mode")
            Setting.NotIncludedInOthers -> listOf("maximal", "stretch", "included", "sub-interval")
            Setting.ResetSearch -> listOf("Reset")
            // A type's own methods (not the relevance and name every list has), so "sort by date" finds its sorts alone.
            else -> if (setting.sorts && setting.section != null) SortKey.entries.filter { it.kind == setting.section }.map { it.label } else emptyList()
        }
    }

    /**
     * How well [name] answers [query]: 0 = the same name, 1 = starts with it, 2 = contains it, null = not a
     * result. Case-insensitive; a blank query lists everything, alphabetically.
     */
    /**
     * User rule 2026-11-04: whether [row], which the case-blind search found for [query], still answers it with the bar's
     * [match] filters ([Filters.matchCase], [Filters.wholeWord]), read by
     * [TaskTreeSearch.ranges]: **the query is ONE phrase** ([matchPhrase]), in a name as in a log entry's whole text —
     * never its terms one by one (anomaly 2026-11-04: both on, "A at " listed and highlighted a log entry for a lone "A").
     */
    fun matchesWith(row: Result, query: String, match: TaskTreeSearch.Options, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): Boolean {
        val entry = (row as? ItemResult)?.takeIf { it.kind in CLAUDE_KINDS }?.let { claudeLogs.find(it.id)?.second }
        return TaskTreeSearch.ranges(entry?.text ?: row.name, matchPhrase(query, match), match).isNotEmpty()
    }

    /**
     * User rule 2026-11-06: **whether one search bar answers [row]** — the bars a formula puts together
     * ([SearchBarFormula]): a blank bar answers everything; with a filter of the bar on, as [matchesWith]; else every
     * term of it — words, or "quoted phrases" — is in the row's name (a log entry's whole text), case aside, as the
     * logs' own search reads a bar ([ClaudeLogSearch]).
     */
    fun barMatches(row: Result, query: String, match: TaskTreeSearch.Options, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): Boolean {
        if (query.isBlank()) return true
        if (match != TaskTreeSearch.Options()) return matchesWith(row, query, match, claudeLogs)
        val entry = (row as? ItemResult)?.takeIf { it.kind in CLAUDE_KINDS }?.let { claudeLogs.find(it.id)?.second }
        val text = entry?.text ?: row.name
        return ClaudeLogSearch.rawTerms(query).all { text.contains(it, ignoreCase = true) }
    }

    /**
     * What the bar holds as the one phrase match case and whole word read ([matchesWith], [matchRanges]): trimmed,
     * unquoted — a regular expression as it is written ([TaskTreeSearch.Options.regex]).
     */
    fun matchPhrase(query: String, match: TaskTreeSearch.Options = TaskTreeSearch.Options()): String =
        if (match.regex) query else query.trim().removeSurrounding("\"").trim()

    internal fun matchRank(name: String, query: String): Int? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return 2
        val n = name.lowercase()
        return when {
            n == q -> 0
            n.startsWith(q) -> 1
            q in n -> 2
            else -> null
        }
    }

    /**
     * **Where a search bar's [query] stands in [text]** (user rule 2026-11-02), the one answer of every highlight: each
     * hit of each of its terms — words, or "quoted phrases" ([ClaudeLogSearch.rawTerms]) — case aside.
     */
    fun matchRanges(text: String, query: String, match: TaskTreeSearch.Options = TaskTreeSearch.Options()): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        // User rule 2026-11-04: with the bar's match case or whole word on, only what matches with them is a hit.
        if (match != TaskTreeSearch.Options()) return TaskTreeSearch.ranges(text, matchPhrase(query, match), match)
        val ranges = ArrayList<IntRange>()
        for (term in ClaudeLogSearch.rawTerms(query)) {
            var at = text.indexOf(term, ignoreCase = true)
            while (at >= 0) {
                ranges += at until at + term.length
                at = text.indexOf(term, at + term.length, ignoreCase = true)
            }
        }
        return ranges
    }

    private fun reminderDetail(chore: ChoreEntry): String {
        val span = chore.daysFormula.ifBlank { formatNumber(chore.spanDays) }
        val cadence =
            when (chore.recurrenceUnit) {
                ChoreRecurrenceUnit.Days, ChoreRecurrenceUnit.Weeks,
                ChoreRecurrenceUnit.Months, ChoreRecurrenceUnit.Years,
                -> "every $span ${chore.recurrenceUnit.label}"
                else -> "$span ${chore.recurrenceUnit.label}"
            }
        return cadence + " · " + hhmm(chore.timeOfDayMinutes)
    }

    private fun formatNumber(value: Double): String =
        if (value == kotlin.math.floor(value)) value.toLong().toString() else value.toString()

    private fun plural(count: Int, noun: String): String = "$count $noun" + if (count == 1) "" else "s"

    private fun hhmm(minutes: Int): String {
        val h = (minutes / 60) % 24
        val m = minutes % 60
        return h.toString().padStart(2, '0') + ":" + m.toString().padStart(2, '0')
    }

    // ----- The added elements ---------------------------------------------------------------------

    /**
     * A row's key: its kind and its id (`Task/…`, `Alarm/…`). What the selection, the check boxes and the added
     * list ([Config.added]) remember a row by — never the row itself, which is rebuilt with the state.
     */
    fun keyOf(result: Result): String =
        when (result) {
            is TaskResult -> taskKey(result.taskId)
            is ItemResult -> result.kind.name + "/" + result.id
        }

    /** User rule 2026-11-25: the Search window of [contextIds], added — a "State in each context" context row's. */
    fun contextsSearchConfig(contextIds: List<String>): Config =
        contextDefault(CONTEXTS_CONTEXT).copy(added = contextIds.map(ContextDomain::keyOf))

    /**
     * **A pair of "Contexts and states"**: its contexts — the elements whose actions section it is about, by key — and its
     * state ([stated]: the action's, which the states field edits over those contexts; false: "no state", the action being
     * about none of them). [keys] null: every element of the kinds the action is not about ([otherContextKinds]), read only
     * when its pop-up window B opens — the account's every element is not listed for a pair nobody opens.
     */
    data class ContextPair(
        val keys: List<String>?,
        val stated: Boolean,
        /**
         * User 2026-12-09 (*"There should be a bin button for every pair"*): removed by its bin — drawn no more, holding
         * nothing, kept at its place so every later pair stays the one the account holds there ([contextPairsOutcome]).
         */
        val removed: Boolean = false,
    )

    /**
     * Anomaly 2026-11-26 (*"in 'Contexts and states' for the element 'Minimum Time', I must find the minimum time of all
     * task elements. If the user never changed minimum time, then there will only be two pairs"*): **the pairs a "Contexts
     * and states" shows for [action]** — EVERY element of its kind ([elements], the account's, not the window's added ones)
     * gathered by the state it has for them ([actionContexts]); the largest group first, then the "no state" pair over every
     * other element (*"useful for when the user changes the search configuration of an action section to make 'Minimum
     * Time' appear even though no task element is in the added elements list section"*), then the other groups (a task
     * whose minimum time was changed). An action about a set as such ([isSetAction]) is about no kind: its [elements] are
     * its group's, one state for them all, and it has no "no state" pair.
     *
     * Anomaly 2026-11-27 (*"the third contexts-states pair hasn't any context, so why is it appearing?"*): no pair without
     * contexts is listed — a new one is made by the row's menu ([withNewPair]), never offered as a row of its own.
     */
    fun actionContextPairs(
        state: SchedulerState,
        action: AddedAction,
        elements: List<Result>,
        /**
         * User 2026-12-09: the keys whose pair comes FIRST — the element whose action row asked for every value
         * ([hasValuePairs]); empty: the largest group first.
         */
        first: Set<String> = emptySet(),
    ): List<ContextPair> {
        val bySize = actionContexts(state, action, elements)
            .sortedByDescending { it.size }
            .map { group -> ContextPair(group.map(::keyOf), stated = true) }
        val asked = bySize.indexOfFirst { pair -> pair.keys.orEmpty().any { it in first } }
        val groups = if (asked <= 0) bySize else listOf(bySize[asked]) + bySize.filterIndexed { i, _ -> i != asked }
        // User 2026-12-09 (*"This is a variable specific to timer elements, right? If one of the element selector row the user
        // adds elements that are not timers, the parent row … should be red"*): no "no state" pair over every element of
        // another kind — replacing rule 2026-11-26's; one of another kind put in a pair turns the row red
        // ([contextPairsOutcome]).
        return groups
    }

    /**
     * User rule 2026-12-09 (*"the value of V associated with an element E can be changed by the user in the action rows
     * associated to E … if the user wants to apply this value to other elements at once, a button would show all pairs
     * (element selector - value selector) of the app, starting with the pair involving E"*; then *"'Contexts and states'
     * is just an example where the element selector selects contexts and the value selector selects states"*): **whether
     * the row of [action] over [members] has the "every value" button** — its value is read off each element
     * ([ownActionState]), so elements can share one and a pair can gather them. Not: an action about a set as such (one
     * pair), one that shows the element itself (a pair per element), a command (nothing held: [Unit]), "Start now" (what
     * it reads is whether it can act, not a value chosen). The pairs are those of "Contexts and states", one funnel.
     * "Parents" and "Notes" are about any element, and each element holds its own ([ANY_ELEMENT_VALUE_ACTIONS]): theirs too.
     */
    fun hasValuePairs(state: SchedulerState, action: AddedAction, members: List<Result>): Boolean =
        if (action in ANY_ELEMENT_VALUE_ACTIONS) members.any { it.kind in CONTEXT_KINDS }
        else action.section != null && !isSetAction(action) && action !in NO_VALUE_ACTIONS &&
            members.any { m -> actionKindOf(m) == action.section && ownActionState(state, action, m).let { it != null && it != Unit } }

    /**
     * User rule 2026-12-09 (*"must be done for everything the user should be able to change, except maybe some
     * exceptions"*): **the actions of a kind that hold no value to give another element**, each with why — every other
     * action of a kind is read off the element ([ownActionState]) and given ([actionStateWrites]), so its row has the
     * button (`EveryValuePairsTest` fails on an action in neither).
     */
    val NO_VALUE_ACTIONS: Set<AddedAction> by lazy {
        setOf(
            // A command: it does something, holds nothing.
            AddedAction.TaskEdit, AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar, AddedAction.PeriodTaskSearch,
            AddedAction.WorkplaceApply, AddedAction.MdAskClaude, AddedAction.AudioListen, AddedAction.PlaylistPlay, AddedAction.TaskDefaultSubtree, AddedAction.TaskAddUnder,
            AddedAction.ShortcutWindow, AddedAction.CategoryAddRule,
            // What it reads is whether it can act, not a value chosen.
            AddedAction.TaskStartNow,
            // A form adding a rule of the user's over the elements' names: the rule is the value, not the element's.
            AddedAction.TaskTimeTotal, AddedAction.TaskGoal, AddedAction.CategoryTimeTotal, AddedAction.CategoryGoal,
            AddedAction.TaskWindowGoal, AddedAction.CategoryWindowGoal,
            // What moves by itself: a quota's progress, read at other times (a run's phase is a value: [ownActionState]).
            AddedAction.QuotaProgress, AddedAction.QuotaLookTimes,
            // The element's place in the tree, its relations to its siblings: given to another, they would be taken from it.
            AddedAction.TaskChildren, AddedAction.TaskPaths, AddedAction.TaskRelativePriority, AddedAction.TaskPriorityWeights,
            // Held by each place the task stands in, not by the task.
            AddedAction.TaskCellCategories,
            // One per element by rule: two shortcuts cannot share a chord.
            AddedAction.ShortcutChord,
            // One for the account: the sleep schedule, the eye breaks' goals, the rules combining periods, what a new task starts with.
            AddedAction.PeriodSleepSchedule, AddedAction.PeriodEyeGoals, AddedAction.PeriodCombinations, AddedAction.TaskNewName, AddedAction.TaskNewCategories,
            AddedAction.CalendarGrid, AddedAction.CalendarDay, AddedAction.CalendarDisplay, AddedAction.CalendarLocks,
            AddedAction.CalendarAutoSchedule, AddedAction.CalendarReminders, AddedAction.CalendarScreenBreaks,
            AddedAction.CalendarPlanTimeLimit, AddedAction.CalendarMinimumTimeWeight, AddedAction.CalendarRules, AddedAction.CalendarGeneratedScript,
            AddedAction.CalendarSleepSchedule,
            // Read-only: what was recorded.
            AddedAction.HistoryRules, AddedAction.HistoryInformation,
            // A list of pairs itself, per context or per element.
            AddedAction.ConfigurationStates, AddedAction.ConfigurationContextStates, AddedAction.OptionPresences,
            AddedAction.ActionContexts, AddedAction.CategoryContextSettings, AddedAction.ContextSettings,
        ) + CLAUDE_ENTRY_ACTIONS
    }

    /**
     * User rule 2026-12-10 (*"If the user wants to do an action for several elements at once, but it is not a value, a
     * button B will show a single element selector as a child of the action row"*; *"I mean every action rows that do
     * actions"*): **the action rows that do something to their elements** — a command, a form adding a rule over them, a
     * change of their parents or categories, a duplicate, a delete. Their row carries B ([hasElementSelector]): its selector
     * row lists the elements the row's own control then acts on, the row's own first. Never a value ([hasValuePairs]: its
     * pairs are its B), never "New" (it makes an element, acts on none), never what is one for the account.
     */
    val SELECTOR_ACTIONS: Set<AddedAction> by lazy {
        AddedAction.entries.filterTo(HashSet()) { it.label == "Duplicate" || it.label == "Delete" } + setOf(
            AddedAction.TaskEdit, AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar, AddedAction.PeriodTaskSearch,
            AddedAction.WorkplaceApply, AddedAction.MdAskClaude, AddedAction.AudioListen, AddedAction.PlaylistPlay, AddedAction.TaskDefaultSubtree, AddedAction.TaskAddUnder,
            AddedAction.ShortcutWindow, AddedAction.CategoryAddRule, AddedAction.TaskStartNow,
            AddedAction.TaskTimeTotal, AddedAction.TaskGoal, AddedAction.CategoryTimeTotal, AddedAction.CategoryGoal,
            AddedAction.TaskWindowGoal, AddedAction.CategoryWindowGoal,
            AddedAction.ElementAddParent, AddedAction.ElementRemoveParent, AddedAction.ElementAddCategory, AddedAction.ElementRemoveCategory,
            AddedAction.TaskAddCategory, AddedAction.TaskRemoveCategory, AddedAction.TaskAddCategoryUnder, AddedAction.TaskRemoveCategoryUnder,
            AddedAction.TaskCopyIds, AddedAction.TaskCollapseSubtrees, AddedAction.TaskAddDefaultSubtree, AddedAction.TaskDeepCopy,
            AddedAction.AlarmTimeNow, AddedAction.ReminderTimeNow, AddedAction.TaskRelationKeep, AddedAction.TaskRelationDrop,
            AddedAction.PlaceOnCalendar,
        )
    }

    /**
     * **Whether the row of [action] carries B, the element selector**: an action of [SELECTOR_ACTIONS], and — user 2026-12-16
     * (*"Every input component allowing the user to trigger an action (button etc…) has a right-click option to allow the
     * user to trigger this event to other elements"*) — every action that is no value ([isValueAction]: its pairs are its B)
     * and not named in [NO_SELECTOR_ACTIONS] with why. B is the "on other elements" row of its right-click menu.
     */
    fun hasElementSelector(action: AddedAction): Boolean =
        action in SELECTOR_ACTIONS ||
            (action !in NO_SELECTOR_ACTIONS && action !in PART_ACTIONS && action !in RETIRED_ACTIONS && !isValueAction(action))

    /** Whether [action] holds a value read off each element ([ownActionState]), its pairs given by "every element's value". */
    fun isValueAction(action: AddedAction): Boolean =
        action in ANY_ELEMENT_VALUE_ACTIONS || (action.section != null && !isSetAction(action) && action !in NO_VALUE_ACTIONS)

    /**
     * User 2026-12-16: **the actions that are no value and whose row has no "on other elements"**, each with why — every
     * other one has it ([hasElementSelector]; `ElementSelectorTest` fails on an action in neither).
     */
    val NO_SELECTOR_ACTIONS: Map<AddedAction, String> by lazy {
        val out = LinkedHashMap<AddedAction, String>()
        for (a in AddedAction.entries) {
            out[a] = when {
                a.label == "New" -> "it makes an element, it acts on none"
                a.section == Kind.AppSetting || a.section == Kind.Calendar -> "one for the account: there is no other element to act on"
                a in CLAUDE_ENTRY_ACTIONS || a.section == Kind.HistoryUnit || a.section == Kind.Notification -> "it reads what was recorded and does nothing"
                a.name.startsWith("DeepCopy") -> "a setting of the one deep copy being made"
                a.name.startsWith("Block") || a == AddedAction.CalendarBlocks -> "its elements are the blocks checked in \"Blocks on the calendar\""
                else -> continue
            }
        }
        fun why(text: String, vararg actions: AddedAction) = actions.forEach { out[it] = text }
        why(
            "one for the account: there is no other element to act on",
            AddedAction.TaskNewName, AddedAction.TaskNewCategories, AddedAction.PeriodSleepSchedule, AddedAction.PeriodEyeGoals,
            AddedAction.PeriodCombinations,
            AddedAction.PeriodReset,
        )
        why(
            "what it edits is the element's own place in the tree, drawn per element",
            AddedAction.TaskChildren, AddedAction.TaskPriorityWeights, AddedAction.TaskRelativePriority, AddedAction.TaskPaths,
            AddedAction.TaskCellCategories,
        )
        why("it reads a progress and does nothing", AddedAction.QuotaProgress, AddedAction.QuotaLookTimes)
        why("one per element by rule: two shortcuts cannot share a chord", AddedAction.ShortcutChord)
        why("its rows' buttons act on the window's own list", AddedAction.OpenEach)
        why(
            "a list of its own, each row about its own element",
            AddedAction.ElementPresses, AddedAction.ElementCallers, AddedAction.CreationSearchAll, AddedAction.ConfigurationStates, AddedAction.ConfigurationContextStates,
            AddedAction.OptionPresences, AddedAction.ActionContexts, AddedAction.CategoryContextSettings, AddedAction.ContextSettings,
        )
        out
    }

    /**
     * User 2026-12-10 (*"when the user selects impossible elements, the action parent gets red with messages"*): **what is
     * wrong with the elements [chosen] in the selector of [action]** — one of another kind than the action's — as the pairs
     * say theirs ([RowProblem]: the warning on the red row, why in its bubble); null: nothing, the action acts
     * on them all. An action about any element ([AddedAction.section] null) takes any.
     */
    fun selectorProblem(action: AddedAction, chosen: List<Result>): RowProblem? =
        selectorProblem(action.section, action.label, chosen)

    /** [selectorProblem] of an action named [label] about the elements of [kind] (any, where null): a run's reset, a menu's step. */
    fun selectorProblem(kind: Kind?, label: String, chosen: List<Result>): RowProblem? {
        if (kind == null) return null
        val wrong = chosen.filter { actionKindOf(it) != kind }
        if (wrong.isEmpty()) return null
        val names = wrong.joinToString(", ") { it.name }
        val warning = "not a ${kind.label}: $names"
        return RowProblem(
            warning,
            why = "\"$label\" acts on ${kind.plural} alone, and $names ${if (wrong.size == 1) "is not one" else "are not"}",
            meanwhile = "While this row is red, the action does nothing: take them out of its elements (its \"$SELECTOR_ROW_TITLE\" row).",
            keys = wrong.map(::keyOf),
        )
    }

    /**
     * User 2026-12-10: **a run's start button given to the elements [keys]** — [running]: each timer or chrono not running
     * started (or resumed); else each running one paused. The value a pair of the start button's B gives.
     */
    fun runValueIntents(state: SchedulerState, keys: List<String>, running: Boolean, nowMillis: Long): List<SchedulerIntent> {
        val ids = keys.toSet()
        val timers = state.timers.filter { Kind.Timer.name + "/" + it.id in ids && it.running != running }.map { t ->
            if (running) SchedulerIntent.StartTimer(t.id, nowMillis) else SchedulerIntent.PauseTimer(t.id, nowMillis)
        }
        val chronos = state.chronos.filter { Kind.Chrono.name + "/" + it.id in ids && it.running != running }.map { c ->
            if (running) SchedulerIntent.StartChrono(c.id, nowMillis) else SchedulerIntent.PauseChrono(c.id, nowMillis)
        }
        return timers + chronos
    }

    /** User 2026-12-10: **a run's reset button over the elements [keys]**: each timer or chrono not idle set back to idle. */
    fun runResetIntents(state: SchedulerState, keys: List<String>): List<SchedulerIntent> {
        val ids = keys.toSet()
        return state.timers.filter { Kind.Timer.name + "/" + it.id in ids && !it.idle }.map { SchedulerIntent.ResetTimer(it.id) } +
            state.chronos.filter { Kind.Chrono.name + "/" + it.id in ids && !it.idle }.map { SchedulerIntent.ResetChrono(it.id) }
    }

    /** B of an action row that does something ([hasElementSelector]): its words, shown and hidden. */
    const val ON_OTHERS_LABEL: String = "on other elements"
    const val ON_OTHERS_HIDE_LABEL: String = "hide its elements"

    /** The title of B's selector row ([hasElementSelector]). */
    const val SELECTOR_ROW_TITLE: String = "elements"

    /** The "Contexts and states" row menu's entry making a pair ([withNewPair]); its id is the menu's "create". */
    const val NEW_PAIR_MENU_LABEL: String = "create a context-state"

    /** User 2026-12-09: the + button making a pair ([withNewPair]), and each pair's bin ([withoutPair]). */
    const val NEW_PAIR_BUTTON: String = "+"
    const val PAIR_BIN_BUTTON: String = "🗑"

    /** [pairs] and a new pair, empty, last: what "create a context-state" makes — its contexts chosen in its "context" row. */
    fun withNewPair(pairs: List<ContextPair>): List<ContextPair> = pairs + ContextPair(emptyList(), stated = true)

    /** **[pairs] once the bin of the pair at [index] was pressed**: it holds nothing, drawn no more ([ContextPair.removed]). */
    fun withoutPair(pairs: List<ContextPair>, index: Int): List<ContextPair> =
        pairs.mapIndexed { i, pair -> if (i == index) ContextPair(emptyList(), stated = true, removed = true) else pair }

    /**
     * **What the elements of [kind] are read from** in [state] — a "Contexts and states" lists them again only when it
     * changes (anomaly 2026-11-26: listed on every state change, they held the UI thread). The state itself for a kind not
     * named here.
     */
    fun contextSourceOf(state: SchedulerState, kind: Kind?): Any =
        when (kind) {
            null -> Unit
            Kind.Task -> state.tasks
            Kind.Category -> state.categories
            Kind.Alarm -> state.alarms
            Kind.Timer -> state.timers
            Kind.Chrono -> state.chronos
            Kind.Quota -> state.quotas
            Kind.Reminder -> state.chores
            Kind.Md -> state.mdElements
            Kind.Audio -> state.audios
            Kind.Playlist -> state.playlists
            else -> state
        }

    /**
     * **The "no state" pair's contexts** ([ContextPair.keys] null): every element of the kinds [action] is not about, by key —
     * read off the UI thread (anomaly 2026-11-26).
     */
    fun otherContextKeys(state: SchedulerState, action: AddedAction): List<String> = otherContexts(state, action).map(::keyOf)

    /** [otherContextKeys] as rows: what the "no state" pair's title names ([contextPairTitle]). */
    fun otherContexts(state: SchedulerState, action: AddedAction): List<Result> =
        results(state, otherContextKinds(action), "", allPaths = { emptyMap() })
            .filter { it.kind in CONTEXT_KINDS }

    /** The kinds whose elements [action] is not about: the "no state" pair's ([ContextPair.keys] null). */
    fun otherContextKinds(action: AddedAction): Set<Kind> = CONTEXT_KINDS - setOfNotNull(action.section)

    /** The kinds an element of which is a context — what pop-up window B of a context field searches. */
    val CONTEXT_KINDS: Set<Kind> by lazy { Kind.entries.toSet() - Kind.Creation - Kind.Option }

    /**
     * **[pairs] once pop-up window B set the contexts of the pair at [index] to [keys]**; no pair is added. User 2026-12-09
     * (walked: *"run every timer created earlier that day"* — added to the "running" pair, they stayed in "idle" too, the
     * row red, nothing written): **an element added to a pair is MOVED there** — taken out of the pair it was in, every
     * element being in one pair; one taken out is in none until another pair holds it (the row says so).
     */
    fun withPairValues(pairs: List<ContextPair>, index: Int, keys: List<String>): List<ContextPair> {
        val added = keys.toSet() - pairs[index].keys.orEmpty().toSet()
        return pairs.mapIndexed { i, pair ->
            when {
                i == index -> pair.copy(keys = keys)
                added.isEmpty() || pair.keys == null -> pair
                else -> pair.copy(keys = pair.keys.filter { it !in added })
            }
        }
    }

    /**
     * User 2026-11-26 (*"Instead of 'context-state 1', give the list of all the contexts as the title"*; the same day,
     * *"I doubt having a program just to give names that reflect what are the current contexts"*): **a pair's row is
     * titled by every one of its contexts' names**, none summarised — "every element that is not a task (4863)" is
     * those 4863 names. Wrapped where too long, never cut. A new pair holds none yet.
     */
    fun contextPairTitle(names: List<String>): String = if (names.isEmpty()) NEW_PAIR_TITLE else names.joinToString(", ")

    /**
     * User 2026-12-09 (*"only 1 line of height"*, then *"Names, then a count"*): **a pair's names on ONE line** — as many
     * whole names as [fits], then "and N more"; [contextPairTitle] where all fit. Null where not even the first fits with
     * its count: the title then wraps, never cut ("No text of the app is cut by …").
     */
    fun namesOnOneLine(names: List<String>, fits: (String) -> Boolean): String? {
        if (names.isEmpty()) return NEW_PAIR_TITLE
        for (k in names.size downTo 1) {
            val text = names.take(k).joinToString(", ") + if (k < names.size) " and ${names.size - k} more" else ""
            if (fits(text)) return text
        }
        return null
    }

    /** The title of the new pair, which holds no context yet. */
    const val NEW_PAIR_TITLE: String = "new: choose its contexts"

    /** The "no state" pair's title while its contexts are still being listed ([otherContexts]). */
    const val LISTING_OTHERS_TITLE: String = "listing the other elements"

    /**
     * User rule 2026-11-26 (*"If the user … removes an element from the added elements list, then the 'Contexts and states'
     * row becomes red with a warning message saying that it is not complete"*): **the elements in no pair** — of the action's
     * kind ([elements]) and, once listed, every other ([others], for the "no state" pair: null while not listed yet, when a
     * "no state" pair still holding them all is taken as holding them). Empty: the pairs are complete.
     */
    fun contextsInNoPair(pairs: List<ContextPair>, elements: List<String>, others: List<String>?): List<String> {
        val held = HashSet<String>()
        var holdsOthers = false
        for (pair in pairs) {
            if (pair.keys == null) holdsOthers = true else held += pair.keys
        }
        // A "no state" pair left whole holds every other element by definition: only the action's own kind is asked.
        val all = if (others == null || holdsOthers) elements else elements + others
        return all.filter { it !in held }.distinct()
    }

    /**
     * User 2026-12-09 (*"the parent row of those pairs of element-value should be red with an error message and a text
     * explaining the problem in an info bubble when hovering over this red row. As long as this parent row is red, the
     * element-value before it is red are still applied"*): **what the pairs' red row says happens
     * while it is red** ([RowProblem.meanwhile]): nothing of the change is written.
     */
    const val PAIRS_MEANWHILE: String =
        "While this row is red, nothing of the change is written: every element keeps the value it had before, " +
            "and the app and the schedulers read that one. Move the elements to the right pair (its \"context\" row), " +
            "or remove a pair with its bin."

    /** What a "Contexts and states" row says while [missing] are in no pair ([contextsInNoPair]); null when none is. */
    fun contextsIncompleteWarning(missing: List<String>, names: (String) -> String): String? {
        if (missing.isEmpty()) return null
        val shown = missing.take(3).joinToString(", ") { names(it) }
        val more = if (missing.size > 3) " and ${missing.size - 3} more" else ""
        return "not complete: $shown$more " + (if (missing.size == 1) "is" else "are") + " in no context-state"
    }

    /**
     * The row menu's "copy path" of the actions section's row at [index] of [rows]: the titles of the rows it hangs from,
     * outermost first, and its own (anomaly 2026-11-26: it was greyed on every action row).
     */
    fun actionRowPath(rows: List<ActionListRow>, index: Int): List<String> {
        val row = rows.getOrNull(index) ?: return emptyList()
        val out = ArrayList<String>()
        var depth = row.depth
        for (i in index - 1 downTo 0) {
            if (depth == 0) break
            if (rows[i].depth < depth) {
                out += rows[i].title
                depth = rows[i].depth
            }
        }
        return out.reversed() + row.title
    }

    /**
     * The row menu's "collapse" of the row at [index] of [rows]: the ids of the open rows it closes ([collapses]) — the
     * row itself where [keepLevels] is 0 (anomaly 2026-11-26: it was greyed on every action row). Empty: nothing to collapse.
     */
    fun openActionRowsUnder(rows: List<ActionListRow>, index: Int, keepLevels: Int = 1): List<String> {
        val row = rows.getOrNull(index) ?: return emptyList()
        val out = ArrayList<String>()
        if (row.open && collapses(0, keepLevels)) out += row.id
        for (i in index + 1 until rows.size) {
            if (rows[i].depth <= row.depth) break
            if (rows[i].open && collapses(rows[i].depth - row.depth, keepLevels)) out += rows[i].id
        }
        return out
    }

    /**
     * User 2026-11-26 (*"Rename Collapse sub-trees to Collapse. On this row, add a field to define the level from there where
     * the children can stay expanded"*; then *"The field must be 0 by default. If the user set it to 1, then the direct
     * children don't disappear but their children get retracted"*): **whether the menu's "collapse" closes a row [level]
     * levels under the row it was opened on** (the row itself 0, its children 1). The [keepLevels] first levels stay as
     * they are, every one from there closes: 0 closes the row and all under it, 1 keeps the row open on its children and
     * closes them, 2 keeps its children open too.
     */
    fun collapses(level: Int, keepLevels: Int): Boolean = level >= keepLevels

    /** The menu's "collapse" level a fresh app starts at ([collapses]): the row and everything under it close. */
    const val COLLAPSE_DEFAULT_LEVEL: Int = 0

    /**
     * **Pop-up window B of a context field**: every context in its results ([CONTEXT_KINDS]) and the pair's own ([keys])
     * in its added elements — the tasks of "45 minutes" for "Minimum time", one less once one of them is changed.
     */
    fun contextFieldConfig(keys: List<String>): Config = contextDefault(CONTEXT_FIELD_CONTEXT).copy(added = keys)

    /**
     * User 2026-12-12 (*"the pop-up window should only show timer elements and a timer creation element"*): **the pop-up of an
     * "elements" field** (B, [hasElementSelector]) of an action on the elements of [kind] — the kind [selectorProblem] judges
     * by: that type alone checked, its creation row first ([withCreatedKindRows], [defaultSortsOf]). The type is the window's
     * own configuration, changed in its ▾: an element of another kind can be chosen then, which is what turns the action red.
     * An action about any element ([kind] null) lists them all.
     */
    fun elementSelectorConfig(kind: Kind?): Config {
        val default = contextDefault(ELEMENT_SELECTOR_CONTEXT)
        return if (kind == null) default else withDefaultSort(default.copy(kinds = setOf(kind)))
    }

    /**
     * What an "elements" field's window comes back with: [kept], unless it was kept before 2026-12-12, in the context of a
     * pair's field, every type checked by no choice of the user's — then [opened].
     */
    fun elementSelectorKept(kept: Config, opened: Config): Config = if (kept.context == opened.context) kept else opened

    /** The calendar element's id ([Kind.Calendar]): there is one. */
    const val CALENDAR_ID: String = "calendar"

    /** The calendar element's row. */
    fun calendarResult(): ItemResult = ItemResult(Kind.Calendar, CALENDAR_ID, "Calendar", "the plan and what was done")

    /** The calendar element's key, as the added elements hold it. */
    val CALENDAR_KEY: String = Kind.Calendar.name + "/" + CALENDAR_ID

    /** Whether [config]'s window shows the calendar: it holds the calendar element (user rule 2026-11-12). */
    fun showsCalendar(config: Config): Boolean = CALENDAR_KEY in config.added

    /**
     * User rule 2026-11-12: **a Search window that is a calendar** — [base] with the calendar element added, the
     * group of its actions and its "Calendar" row open, so the calendar is what the actions section shows. What the
     * calendar window was, and what every way to "open the calendar" opens now.
     */
    fun calendarWindowConfig(base: Config? = null): Config {
        if (base == null) return contextDefault(CALENDAR_CONTEXT)
        val added = (base.added - CALENDAR_KEY) + CALENDAR_KEY
        val group = calendarActionGroup(base)
        val open =
            listOfNotNull(group?.id, group?.let { microGroupId(it, AddedAction.CalendarGrid) })
                .filter { !isActionRowOpen(base, it, top = it == group?.id) }
        return base.copy(added = added, toggledActionRows = base.toggledActionRows + open)
    }

    /** The group of actions the calendar element stands in, in a window of [base] ([calendarWindowConfig]). */
    private fun calendarActionGroup(base: Config): ActionGroup? {
        val calendar = calendarResult()
        val groups = actionGroups(actionsFor(addedActions(base.actionQuery, Kind.entries.toSet(), setOf(Kind.Calendar)), listOf(calendar)), listOf(calendar))
        return groups.firstOrNull { g -> g.members.any { keyOf(it) == CALENDAR_KEY } }
    }

    /**
     * User rule 2026-11-21: the "Calendar" row of a calendar window's actions section ([calendarWindowConfig]) — the row
     * whose content is the calendar, which the default Calendar menu button's window opens scrolled to.
     */
    fun calendarActionRowId(base: Config = Config(kinds = setOf(Kind.Calendar))): String? =
        calendarActionGroup(base)?.let { microGroupId(it, AddedAction.CalendarGrid) }

    /** A task's key — its result row's, and a cell of an expanded row's sub-tree that holds it. */
    fun taskKey(taskId: TaskId): String = Kind.Task.name + "/" + taskId.value

    /** [added] with [keys] appended in order — each key once, where it was first added. */
    fun withAdded(added: List<String>, keys: List<String>): List<String> = (added + keys).distinct()

    /**
     * The rows [keys] name, in their order, built exactly as the result list builds them ([taskResults],
     * [itemResults]) — so an added row reads as it did when it was found. A key whose element is gone lists
     * nothing. Only the kinds the keys hold are walked.
     */
    fun resolve(
        state: SchedulerState,
        keys: List<String>,
        allPaths: () -> Map<TaskId, List<List<String>>> = { allPathsInAnyTree(state) },
        windows: List<WindowEntry> = emptyList(),
        schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(),
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
    ): List<Result> {
        if (keys.isEmpty()) return emptyList()
        val kinds = keys.mapNotNullTo(LinkedHashSet()) { key -> Kind.entries.firstOrNull { it.name == key.substringBefore('/') } }
        val found = HashMap<String, Result>()
        for (kind in kinds) {
            // An option is no element of the account: it is named by its key ([optionKey]).
            if (kind == Kind.Option) {
                keys.filter { it.startsWith(Kind.Option.name + "/") }.forEach { key ->
                    val name = key.substringAfter('/')
                    found.getOrPut(key) { ItemResult(Kind.Option, name, name, "") }
                }
                continue
            }
            // User 2026-12-16: a default configuration past the first is its own "New …" row ([DefaultLevels]).
            if (kind == Kind.Creation) {
                keys.filter { it.startsWith(Kind.Creation.name + "/") && '@' in it }.forEach { key ->
                    val id = key.substringAfter('/')
                    DefaultLevels.levelOf(id)?.let { (k, level) -> found.getOrPut(key) { ItemResult(Kind.Creation, id, DefaultLevels.creationName(k, level), "") } }
                }
            }
            // Anomaly 2026-11-15 (*"the added elements list is empty"*: the global root, added from a "list of parents"
            // that lists it, was dropped here): a key is named by the very rows a search lists ([kindRows]), with
            // everything any list can show — the global root, and a window as one window or one window TYPE, whichever
            // the list it was added from showed.
            val rows =
                kindRows(state, kind, "", allPaths, windows, schedulerRuns, claudeLogs, withRoot = true) +
                    if (kind == Kind.Window) kindRows(state, kind, "", allPaths, windows, schedulerRuns, claudeLogs, windowTypesOnly = true) else emptyList()
            for (row in rows) found.getOrPut(keyOf(row)) { row }
        }
        return keys.mapNotNull { found[it] }
    }

    /**
     * What can be done to **every added element at once** — the Search window's top right quarter lists those of
     * the kinds in the list, and the Added elements configurations window lists them all, in sections, the way
     * the Configuration Search window lists [Setting]s: [section] null is about the list as a whole.
     */
    enum class AddedAction(val section: Kind?, val label: String) {
        /**
         * **The first micro group of every macro group** (user rule 2026-10-13: *"Both 'Open all' and 'Remove from
         * list' buttons must be in the first micro group of each macro group"*): the two buttons about the group's
         * elements as rows of the added elements list — open them, take them off it ([actionGroups]).
         */
        OpenEach(null, "Open or remove from the list"),
        /**
         * User rule 2026-11-02: the added elements' parents and categories ([ElementTree]): a selector of elements, and
         * beside it a button adding the element the window comes from ([Config.elementSource]).
         */
        /**
         * User rule 2026-11-12: *"In any element, there must be a parent action, and among the children there must be the
         * [list of parents] and a field to add new parents."* Its children are the fields of [ParentsChild]: the parents as a
         * Search window of its search section alone, each with its drop button ([parentsListConfig]), and the field of
         * "Add a parent". It replaced the two actions below, retired ([RETIRED_ACTIONS]).
         */
        ElementParents(null, "Parents"),
        /**
         * User rule 2026-11-19: *"In the action section for an element (like a task element), the user can add md elements."*
         * The md elements associated with the added elements, each edited in place and dissociated by its ✕, and the
         * button adding a new one associated with them all ([MdDomain]). No parent and no child: an association.
         */
        ElementMd(null, "Notes (md elements)"),
        /**
         * User 2026-12-16 (*"Every element defines display modes in the action section, like a 'check box' mode"*): **how the
         * element's row is drawn in every list** ([ElementDisplayModes]): a plain row, or a check box at its left.
         */
        ElementDisplayMode(null, "Display mode"),
        /** `docs/general/window_row.md` § *Elements*: **the element's list of associations**, any elements ([Associations.of]). */
        ElementAssociations(null, "Associations"),
        /** `docs/general/window_row.md` § *Elements*: **the elements that have this one in their associations** ([Associations.having]). */
        ElementAssociatedIn(null, "In the associations of"),
        /** `docs/general/window_row.md` § *Elements*: **"any lists of elements with any title"**: those the user makes on the element ([ElementLists]). */
        ElementTitledLists(null, "Lists of elements"),
        /** `docs/general/window_row.md` § *Elements*: **the element's list of categories**, any elements — a task of a task included ([ElementCategories]). */
        ElementAllCategories(null, "In the categories"),
        /** `docs/general/window_row.md` § *Elements*: **the elements that have this one as a category**, any elements ([ElementCategories.membersOf]). */
        ElementInCategory(null, "Elements in this category"),
        /** `docs/general/window_row.md` § *Elements*: **a priority value for any element** but a task, whose own rows give it ([ElementPriorities]). */
        ElementPriority(null, "Priority"),
        /** `docs/general/window_row.md` § *Elements*: **a row for timers**: the timers associated with the element, their runs on it ([Associations.either]). */
        ElementTimers(null, "Timers"),
        /** `docs/general/window_row.md` § *Caller*: **the pop-up windows the element's row opens**, each one's search configuration and parts ([CallerWindows]). */
        ElementCallers(null, "Windows its row opens"),
        /** `docs/general/directed graph.md`: **the category sub-list the element is in**: the others it stands with in the category tree, and only them. */
        ElementSubList(null, "Category sub-list"),
        /** `docs/general/directed graph.md`: **the formula of the element** ([GraphFormulas]), and its parts that say what must not be above or below it ([GraphRules]). */
        ElementNever(null, "Formula"),
        /** User 2027-01-02: **the direct children of the element**; one added has the formula "my direct parent is" it ([GraphFormulas.withParent]). */
        ElementQuickAdd(null, "Direct children"),
        /**
         * User rule 2026-11-26 (*"each element has in the action section the behavior of when [it] is clicked, when it is
         * double-clicked etc…"*): **what each press does on a row of the added elements' kinds, in each context**
         * ([PressDomain.groups]) — each group a context row (opening a window of those contexts, added) and its presses.
         */
        ElementPresses(null, "Clicks and keys"),
        ElementAddParent(null, "Add a parent"),
        ElementRemoveParent(null, "Remove a parent"),
        ElementAddCategory(null, "Add a category"),
        ElementRemoveCategory(null, "Remove a category"),
        /**
         * User 2026-12-01 (*"This category defines that every context associated to it set to on the search configuration
         * element…"*): what the category sets in every context it is given ([ContextDomain.categorySettingsOf]), set in its
         * own configurations tree.
         */
        CategoryContextSettings(Kind.Category, "Settings in its contexts"),
        /** User 2026-12-01: the added contexts' own search configurations, set in a configurations tree for them all. */
        ContextSettings(Kind.Context, "Their search configurations"),
        /** The calendar's "add…" (user rule 2026-10-01): every added element that can go there, at the filter's instant. */
        PlaceOnCalendar(null, "Add to the calendar"),
        /**
         * User rule 2026-10-05: a Search window on every blue outlined block the added elements have on the calendar
         * ([blocksSearchConfig]).
         */
        CalendarBlocks(null, "Blocks on the calendar"),
        /**
         * User rule 2026-10-07: the blocks the added elements have on the calendar at an instant, held by a press on
         * the action's button and following the pointer over the calendar until it is released ([calendarDragTargets]).
         */
        DragOnCalendar(null, "Drag on the calendar"),
        /**
         * User rule 2026-11-25 (*"the search window is the only window of the app"*): what the calendar's block editors
         * asked — the task panel's, the period's, the reminder tag's — as rows over the blocks checked in "Blocks on the
         * calendar" ([Config.pickedBlocks]), all in the "Checked blocks" group ([BLOCK_ACTIONS]). Each writes at once
         * through the panel's own intent ([blockPanelIntent]), as the editors' Save did.
         */
        BlockTask(null, "Task of the checked blocks"),
        BlockPins(null, "Pins of the checked blocks"),
        BlockRepeat(null, "Repeat every (days)"),
        BlockOpenBounds(null, "Open bounds (∞)"),
        BlockReminderTag(null, "Reminder tag"),
        /**
         * `docs/scheduler/calendar requirements.md`: *"Any interval of element can be associated with a category."* The
         * categories the checked blocks carry ([org.example.project.scheduler.model.TaskPanel.categoryIds]), given or taken
         * off each ([SchedulerIntent.SetPanelsCategory]: the edit makes it the user's).
         */
        BlockCategories(null, "Categories of the checked blocks"),
        ClearList(null, "Remove every element from the list"),
        /**
         * An added CREATION row (user rule 2026-10-04): a Search window on every element of the kind the row makes —
         * "New quota" leads to all the quotas ([kindSearchConfig]). One button per kind among the added creation rows.
         */
        CreationSearchAll(Kind.Creation, "Search every element of the kind"),
        /**
         * User 2026-12-01 (*"modify the name of the task, then make it back to the default name"*): **the added tasks' name**
         * — one field over them all (empty unless they share one), and the button giving each its default name
         * ([TaskNaming.defaultNameOf]). A task had no name of its own among its actions: it was renamed in a tree's cell.
         */
        TaskName(Kind.Task, "Name"),
        TaskAddCategory(Kind.Task, "Add a category"),
        /**
         * User 2026-12-09 (walked: *"Create a category A, give it to task T and every task descendant of T"*): the category
         * given to each added task AND every task under it, in one unit — "Add a category" gives it to the task alone.
         */
        TaskAddCategoryUnder(Kind.Task, "Add a category to it and every task under it"),
        TaskRemoveCategory(Kind.Task, "Remove a category"),
        TaskRemoveCategoryUnder(Kind.Task, "Remove a category from it and every task under it"),
        TaskMinimumTime(Kind.Task, "Minimum time"),
        /**
         * User 2026-12-09 (*"a set of tasks must appear at least 15h in a specific time interval"*): a total of time the
         * added tasks must have between two instants — a line of the user's rules ([TimeTotals]), written by a form.
         */
        TaskTimeTotal(Kind.Task, "At least this much time between two dates"),
        /** User 2026-12-31 (*"Extend them"*): a goal of the form of the eye breaks' on the added tasks ([WindowGoals]). Written by a form. */
        TaskWindowGoal(Kind.Task, "At least this often"),
        /**
         * User 2026-12-09 (*"The user can customize as much as they want the optimization goals"*): a goal of the
         * user's rules on the added tasks ([UserGoals]) — less of them, or more, and how much it weighs against the
         * percentages. Written by a form.
         */
        TaskGoal(Kind.Task, "Less of it, or more: a goal of the scheduler"),
        // The title of every added one of the kind at once (user rule 2026-10-02): empty unless they all share one.
        AlarmTitle(Kind.Alarm, "Title"),
        /**
         * User rule 2026-10-12, of SEVERAL added timers ([actionsFor]): a timer's "Run" ([TimerRun], each timer's own)
         * for the timer with the lowest countdown — or for the timers checked in its drop-down
         * ([Config.pickedTimers]), which lists them all from the lowest countdown up, each with its title.
         */
        TimerLowestCountdown(Kind.Timer, "Lowest countdown"),
        /**
         * User rule 2026-10-14 (anomaly: *"in the chrono element, I don't see the countdown group … similar to the timer
         * element"*): [TimerLowestCountdown] for SEVERAL added chronos — the run of the chrono with the highest count, or
         * of those checked in its drop-down ([Config.pickedChronos]), which lists them from the highest count down.
         */
        ChronoHighestCount(Kind.Chrono, "Highest count"),
        TimerTitle(Kind.Timer, "Title"),
        ChronoTitle(Kind.Chrono, "Title"),
        QuotaTitle(Kind.Quota, "Title"),
        ReminderTitle(Kind.Reminder, "Title"),
        // A new element of the section's kind, and a copy of each added one (user rule 2026-10-01).
        TaskNew(Kind.Task, "New"),
        /**
         * User 2026-12-01: **the naming system a new task is named by, and its chain of defaults**
         * ([NewTaskDefaults.naming]) — each level a field and its "back to its default". The default configuration's alone
         * ([DEFAULT_ONLY_ACTIONS]), in "Default configuration of a new task".
         */
        TaskNewName(Kind.Task, "Name of a new task"),
        /** User 2026-12-01: the categories a new task is given ([NewTaskDefaults.categoryIds]) — "can use token" by default. */
        TaskNewCategories(Kind.Task, "Categories of a new task"),
        TaskDuplicate(Kind.Task, "Duplicate"),
        CategoryNew(Kind.Category, "New"),
        CategoryDuplicate(Kind.Category, "Duplicate"),
        PeriodNew(Kind.RestrictivePeriod, "New"),
        PeriodDuplicate(Kind.RestrictivePeriod, "Duplicate"),
        AlarmNew(Kind.Alarm, "New"),
        AlarmDuplicate(Kind.Alarm, "Duplicate"),
        TimerNew(Kind.Timer, "New"),
        TimerDuplicate(Kind.Timer, "Duplicate"),
        ChronoNew(Kind.Chrono, "New"),
        ChronoDuplicate(Kind.Chrono, "Duplicate"),
        QuotaNew(Kind.Quota, "New"),
        QuotaDuplicate(Kind.Quota, "Duplicate"),
        /**
         * The bin, beside "New" and "Duplicate" — ABOVE the quota's editors, which are one block per added quota: at the
         * end of the section it sat under six of each with six quotas added, and was not found (anomaly 2026-10-04).
         */
        QuotaDelete(Kind.Quota, "Delete"),
        ReminderNew(Kind.Reminder, "New"),
        ReminderDuplicate(Kind.Reminder, "Duplicate"),
        // A task cell's right-click menu (`taskCellMenuActions`), over every added task.
        TaskStartNow(Kind.Task, "Start now"),
        TaskEdit(Kind.Task, "Edit task"),
        TaskGoToTree(Kind.Task, "Go to task tree"),
        TaskGoToCalendar(Kind.Task, "Go to calendar"),
        TaskCopyIds(Kind.Task, "Copy task ids"),
        /**
         * User rule 2026-12-01 (*"completely wiping it out should need some navigations in a tree of rows"*): **the added
         * tasks wiped out of the account** ([SchedulerIntent.WipeTasks]) — the one way a task leaves it. Delete in the tree
         * takes a row away and keeps the task. Reached: the task's actions › Copy, create & delete › Delete.
         */
        TaskDelete(Kind.Task, "Delete"),
        /**
         * User rule 2026-11-25 (*"Transform the deep copy window into a search window where every action is a row"*): the
         * deep copy window's controls are rows of a "Deep copy" group inside the group of the added tasks
         * ([DEEP_COPY_ACTIONS], [ActionGroup.tag]): this one copies the added tasks' first live cells down to the depth and
         * with what the rows above it say, which are the account's settings ([SchedulerState.deepCopyMaxDepth], the
         * `copy*` flags), written as they are changed.
         */
        // User 2026-11-26 (*"deep copy is supposed to open a pop-up window with rows to select what kind of deep copy the
        // user wants. Why would it be only for tasks?"*): about every element, its children its sub-tree
        // ([ElementTree.childrenOf]); what only a task carries is offered where a task is added ([DEEP_COPY_TASK_ACTIONS]).
        TaskDeepCopy(null, "Copy to the clipboard"),
        DeepCopyMaxDepth(null, "Maximum depth"),
        DeepCopyWholeSubtree(null, "Copy the entire sub-tree"),
        DeepCopyIds(null, "Copy the ids"),
        DeepCopyTitles(null, "Copy the titles"),
        DeepCopyWeightTables(null, "Copy the priority weight tables"),
        DeepCopyPercentages(null, "Copy priority percentages"),
        DeepCopyMinimumTime(null, "Copy minimum time"),
        DeepCopyText(null, "Copy the task text"),
        DeepCopyExcludeTitle(null, "Exclude elements with title"),
        DeepCopyPath(null, "Copied down to"),
        DeepCopyReset(null, "Reset the deep copy settings"),
        TaskCollapseSubtrees(Kind.Task, "Collapse sub-trees"),
        TaskAddDefaultSubtree(Kind.Task, "Add default sub-tree"),
        /**
         * User rule 2026-11-11: the default sub-tree's window, which the task tree window's configuration section opened
         * until that window was removed: a task element's actions are where it is reached now.
         */
        TaskDefaultSubtree(Kind.Task, "Default sub-tree"),
        // The task edit window's sections (`TaskEditWindow`), over every added task.
        TaskAddUnder(Kind.Task, "Add under"),
        /**
         * User rule 2026-11-12: each added task's **children, as tree cells** — the drawing an expanded row shows its
         * sub-tree with — so they are edited as the tree's cells are, the switch between renaming and changing the id
         * in their Edit Mode included (a result row has none).
         */
        TaskChildren(Kind.Task, "Children"),
        TaskResilience(Kind.Task, "Resilience"),
        TaskScheduleUnit(Kind.Task, "Schedule unit"),
        /**
         * User rule 2026-11-16: *"In a task element, the user can define the evolution of its presence ratio target and its
         * minimum length target with any mathematical formula."* — the task's weight under each of its parents, a formula
         * of the instant ([TimeFormula]) per place.
         */
        /**
         * User rule 2026-11-20: *"The priority weights table and the relative priority manager must actually be found in
         * the action section."* — the weight table of each sub-list an added task stands in, and the relative priority of
         * each added task, drawn here as their windows draw them: what a default presence ratio target evolution reads.
         */
        TaskPriorityWeights(Kind.Task, "Priority weights"),
        TaskRelativePriority(Kind.Task, "Relative priority"),
        TaskPresenceFormula(Kind.Task, "Presence ratio target"),
        TaskInputs(Kind.Task, "Inputs"),
        /** User rule 2026-11-16: the task's minimum length, in minutes, a formula of the instant ([TimeFormula]). */
        TaskMinimumFormula(Kind.Task, "Minimum length target"),
        /**
         * User rule 2026-11-13: **the name of the tree a task belongs to** — the title of its root, the task standing directly
         * under the global root (user rule 2026-11-16: a tree IS that task, [TaskTreesAsTasks]). *"the tree action should be
         * in all tasks belonging to a tree"*: listed for every task of a tree ([TaskResult.treeRoots]).
         */
        TaskTreeName(Kind.Task, "Tree name"),
        TaskPaths(Kind.Task, "Paths"),
        /**
         * PRD §9 (user rule 2026-10-03): each added schedulable task's **set of tasks** — what it fulfils while it is on
         * the calendar, each at a percentage ([org.example.project.scheduler.model.Task.fulfilment]).
         */
        TaskFulfilment(Kind.Task, "Set of tasks"),
        /** …and the other way round: the tasks whose set holds each added task, their percentage for it editable here. */
        TaskFulfilledBy(Kind.Task, "Fulfilled by"),
        /**
         * User rule 2026-10-03: each added task's occurrences, by path, each with the task cell categories it carries —
         * given and taken one occurrence at a time ([SchedulerIntent.SetCellCategory], [SchedulerIntent.AddCellCategory]).
         */
        TaskCellCategories(Kind.Task, "Task cell categories"),
        // A category's settings, each ONE control over every added category (user rule 2026-10-02) — no editor per
        // category. A name is unique, so the field is the one category's when one is added.
        CategoryName(Kind.Category, "Name"),
        CategoryRules(Kind.Category, "Rules"),
        CategoryAddRule(Kind.Category, "Add a rule"),
        /** User 2026-12-09: a total of time the added categories' tasks must have between two instants ([TimeTotals]). */
        CategoryTimeTotal(Kind.Category, "At least this much time between two dates"),
        /** User 2026-12-31: a goal of the form of the eye breaks' on the added categories' tasks ([WindowGoals]). */
        CategoryWindowGoal(Kind.Category, "At least this often"),
        /** User 2026-12-09: a goal of the user's rules on the added categories' tasks ([UserGoals]). */
        CategoryGoal(Kind.Category, "Less of it, or more: a goal of the scheduler"),
        /**
         * User rule 2026-10-03: whether the added categories are carried by task cells (one occurrence each) or by task
         * ids (every occurrence) — [SchedulerIntent.SetCategoryKind]. It replaced "Share of its sub-list", which a rule
         * at distance 1 now says and holds.
         */
        CategoryKind(Kind.Category, "Task cell category"),
        /**
         * User 2026-12-01 (*"A quota associated with this category progresses only on tasks associated with the category
         * 'can use token'"*): the categories of tasks the quotas carrying the added categories progress on
         * ([org.example.project.scheduler.model.Category.quotasProgressOn]).
         */
        CategoryQuotasProgressOn(Kind.Category, "Its quotas progress only on tasks of"),
        /**
         * User 2027-01-01 (*"a day where the user can't use Gemini"*): the quotas that stand still while a task carrying the
         * added categories is on the line ([org.example.project.scheduler.model.Category.stopsQuotas]).
         */
        CategoryStopsQuotas(Kind.Category, "Quotas its tasks stop"),
        AlarmOnOff(Kind.Alarm, "State"),
        // An alarm's settings, each ONE field over every added alarm (user rule 2026-10-02: no editor per alarm).
        /**
         * The time of day, and (user rule 2026-10-18) the DATE: blank for an alarm that rings on its days, else the one
         * date it rings on ([org.example.project.scheduler.model.AlarmEntry.onlyOnEpochDay]).
         */
        AlarmTime(Kind.Alarm, "Date and time"),
        AlarmDays(Kind.Alarm, "Days"),
        AlarmRingsFor(Kind.Alarm, "Rings for"),
        AlarmRepeat(Kind.Alarm, "Repeat"),
        AlarmAlert(Kind.Alarm, "Alert"),
        /** The bin: every added one of the kind deleted from the account ([AddedCommand.Delete]). */
        AlarmDelete(Kind.Alarm, "Delete"),
        // The same for the other kinds (user rule 2026-10-02: "don't do that just for alarms"): a timer's, a
        // chrono's and a reminder's settings are ONE field each over every added one, and each kind has its bin.
        TimerDuration(Kind.Timer, "Duration"),
        TimerRingsFor(Kind.Timer, "Rings for"),
        TimerBelowZero(Kind.Timer, "Below zero"),
        TimerAlert(Kind.Timer, "Alert"),
        TimerDelete(Kind.Timer, "Delete"),
        ChronoDelete(Kind.Chrono, "Delete"),
        // User rule 2026-10-03: a quota's settings, one control over every added quota, and where each one stands.
        /** Each added quota's target progression now: the percentage, the amount due, the loop and its renewal. */
        QuotaProgress(Kind.Quota, "Target progression"),
        /** User rule 2026-10-08: the other times each added quota is looked at, and its progression at each. */
        QuotaLookTimes(Kind.Quota, "Progression at other times"),
        QuotaAmount(Kind.Quota, "Amount"),
        /** The first loop's start and end, and whether it repeats. */
        QuotaLoop(Kind.Quota, "Loop"),
        /** How many times the percentage runs from 0 to 100 % in one period ([QuotaEntry.renewals]). */
        QuotaRestarts(Kind.Quota, "Restarts"),
        /** The quota's resilience to each kind of restrictive period, a task's own. */
        QuotaResilience(Kind.Quota, "Resilience"),
        /** User 2027-01-01: what each added quota looks for on the line, as a search ([QuotaEntry.movesOn]). */
        QuotaMovesOn(Kind.Quota, "Moves only while on the calendar"),
        /** The other way round ([QuotaEntry.standsStillOn]). */
        QuotaStillOn(Kind.Quota, "Stands still while on the calendar"),
        /** The list of the periods with something particular — its restarts, its own end, its amount factor — and "add". */
        QuotaLoops(Kind.Quota, "Particular loops"),
        ReminderEvery(Kind.Reminder, "Every"),
        ReminderTime(Kind.Reminder, "Time"),
        ReminderConstraint(Kind.Reminder, "Constrained in"),
        ReminderAlert(Kind.Reminder, "Alert"),
        ReminderDelete(Kind.Reminder, "Delete"),
        // User rule 2026-10-12: a keyboard shortcut's actions. "New" makes a chord for a window; the chord of every
        // shortcut is set here; a window's shortcut also says which window, and can be deleted.
        /**
         * User rule 2026-11-25 (*"the search window is the only window of the app"*): the Task relations window's two
         * buttons, over the added pairs — "keep" files a pair in the first section, "strike off" takes a kept one off the
         * list (and the weight-table row it was made of) ([SchedulerIntent.KeepTaskRelation], [SchedulerIntent.DropTaskRelation]).
         */
        TaskRelationKeep(Kind.TaskRelation, "Keep"),
        TaskRelationDrop(Kind.TaskRelation, "Strike off the list"),
        ShortcutNew(Kind.Shortcut, "New"),
        ShortcutChord(Kind.Shortcut, "Chord"),
        ShortcutWindow(Kind.Shortcut, "Window"),
        ShortcutDelete(Kind.Shortcut, "Delete"),
        CategoryDelete(Kind.Category, "Delete"),
        // The time of day put on the clock's (user rule 2026-10-02): every added alarm, every added reminder.
        AlarmTimeNow(Kind.Alarm, "Set to the current time"),
        ReminderTimeNow(Kind.Reminder, "Set to the current time"),
        /** The sound setting's slider ([AppSettingEntry.Sound], [SchedulerIntent.SetSoundVolume]). */
        /**
         * User rule 2026-11-12: **the calendar element's actions** — the calendar itself, drawn in a row of its own
         * height ([CalendarGrid]); the day selector; its display and its locks, this window's own view of it; and the
         * account's switches the calendar window held, drawn by the menu's own code.
         */
        CalendarGrid(Kind.Calendar, "Calendar"),
        CalendarDay(Kind.Calendar, "Day"),
        CalendarDisplay(Kind.Calendar, "Display"),
        CalendarLocks(Kind.Calendar, "Lock"),
        CalendarAutoSchedule(Kind.Calendar, "Auto schedule"),
        CalendarReminders(Kind.Calendar, "Reminders"),
        CalendarScreenBreaks(Kind.Calendar, "Eye breaks"),
        CalendarPlanTimeLimit(Kind.Calendar, "Allocated resources (q)"),
        CalendarMinimumTimeWeight(Kind.Calendar, "Minimum time weight"),
        /** The user's rules in the formal syntax (`docs/scheduler/scheduler requirements.md` R25–R49, `UserRules`). */
        CalendarRules(Kind.Calendar, "Rules"),
        /** The generated script that places what the calendar shows ahead of the now line, read and edited as text. */
        CalendarGeneratedScript(Kind.Calendar, "Generated script"),
        CalendarSleepSchedule(Kind.Calendar, "Sleep schedule"),
        SoundVolume(Kind.AppSetting, "Global volume"),
        /** The voice's and the notifications' switches ([AppSettingEntry.Voice], [AppSettingEntry.Notifications]). */
        VoiceSwitch(Kind.AppSetting, "Voice"),
        NotificationsSwitch(Kind.AppSetting, "Notifications"),
        TimerRun(Kind.Timer, "Run"),
        /**
         * User 2026-12-09 (*"Under the 'run' row … 3 rows instead. And at the right of each row, a button to show all pairs
         * of element-value"*): **when a timer ends** — a row of "Run" ([PART_ACTIONS]), never listed on its own: the value
         * its row's pairs read and give ([ownActionState], [actionStateWrites]).
         */
        TimerEnds(Kind.Timer, "Ends"),
        /** User 2026-12-10: **how long a timer has run** — a row of "Run" too ([PART_ACTIONS]), given by moving its countdown. */
        TimerElapsed(Kind.Timer, "Elapsed"),
        /**
         * User 2026-12-16 (*"right-clicking the minute field of the countdown row in the actions of a timer shows a row that
         * when clicked shows element-value pairs"*): **each field of a timer's countdown is a value** — its hours, its
         * minutes, its seconds, as the field shows them ([TimerDomain.countdownOf]); a row of "Run" ([PART_ACTIONS]), never
         * listed on its own. A running countdown's change as it runs, so its pairs, and the groups sharing one, change too.
         */
        TimerCountdownHours(Kind.Timer, "Countdown hours"),
        TimerCountdownMinutes(Kind.Timer, "Countdown minutes"),
        TimerCountdownSeconds(Kind.Timer, "Countdown seconds"),
        ChronoRun(Kind.Chrono, "Run"),
        // The period edit window's sections (removed 2026-10-01), over every added period.
        /**
         * User rule 2026-10-13 (*"put the sleep configurations in the sleep period actions instead of the calendar
         * window"*): the Sleep schedule's fields — the night's times, the goal and its date, the two lengths. The
         * SLEEP period's own, and no other period's ([isSleepPeriod]).
         */
        PeriodSleepSchedule(Kind.RestrictivePeriod, "Sleep schedule"),
        PeriodDrawing(Kind.RestrictivePeriod, "Drawing"),
        /**
         * User rule 2026-10-15: *"configurations in the restrictive periods that allow the user to get a notification at
         * x time before the period"* — the leads of each added period's notices ([SchedulerIntent.SetPeriodNotices]).
         */
        PeriodNotices(Kind.RestrictivePeriod, "Notifications before"),
        /**
         * User rule 2026-10-16: *"tell if a notification must tell everything there is in the timeline during this
         * period and right after"* — over every added period ([SchedulerIntent.SetPeriodTellsTimeline]); on by default
         * for the 5 and 15 minute screen breaks.
         */
        PeriodTellsTimeline(Kind.RestrictivePeriod, "Notifications tell the timeline"),
        /** User 2026-12-30: an eye break starts with the guided squeeze-blinks ([BlinkSet]). The eye breaks' own, and no other period's ([isEyeBreak]). */
        PeriodGuidesBlinks(Kind.RestrictivePeriod, "Guided blinks at the start"),
        /** What the eye breaks and the squeeze-blinks are placed for ([EyeGoals], [org.example.project.scheduler.model.BlinkGoal]): the eye breaks' own. */
        PeriodEyeGoals(Kind.RestrictivePeriod, "Optimization goals"),
        /**
         * User rule 2026-10-13: *"add the button to open a calendar window that shows all the notifications selected,
         * which are all the notifications of the macro group in the action section"* — a calendar window whose chips
         * are the group's notifications ([CalendarNotifications]).
         */
        NotificationCalendar(Kind.Notification, "Calendar"),
        PeriodCombinations(Kind.RestrictivePeriod, "Combinations"),
        PeriodTaskSearch(Kind.RestrictivePeriod, "Search its tasks"),
        PeriodDelete(Kind.RestrictivePeriod, "Delete"),
        PeriodReset(Kind.RestrictivePeriod, "Reset the default periods"),
        /**
         * Everything known of each added history unit, each fact with its copy button (user rule 2026-10-03): what the
         * History window's row and its information window showed, which a history unit's row opened until then.
         */
        /**
         * Anomaly 2026-10-06: the set of rules of an added scheduler-engine row was the LAST line of "Information",
         * under the whole rule state — one line per task of the account — and was not found. It is an action of its
         * own, listed first: the rules the engine returned, as the text the requirements ask for, with its copy button.
         */
        HistoryRules(Kind.HistoryUnit, "Set of rules"),
        HistoryInformation(Kind.HistoryUnit, "Information"),
        /**
         * The Claude Code logs (user rule 2026-10-18: *"it's in the action section that the user must see the content of
         * the added elements, where the user can see the prompts of prompt elements"*): each added entry's whole text,
         * the prompt an answer or a reasoning chain followed, and the session it was written in — each with its copy
         * button.
         */
        PromptText(Kind.ClaudePrompt, "Prompt"),
        PromptSession(Kind.ClaudePrompt, "Session"),
        AnswerText(Kind.ClaudeAnswer, "Answer"),
        AnswerPrompt(Kind.ClaudeAnswer, "In reply to"),
        AnswerSession(Kind.ClaudeAnswer, "Session"),
        ReasoningText(Kind.ClaudeReasoning, "Reasoning chain"),
        ReasoningPrompt(Kind.ClaudeReasoning, "In reply to"),
        ReasoningSession(Kind.ClaudeReasoning, "Session"),
        /** The logs' app setting's control: the directory they are read from ([AppSettingEntry.ClaudeLogs]). */
        ClaudeLogsDirectory(Kind.AppSetting, "Claude Code logs directory"),
        /** Every sound of the app off on this device ([AppSettingEntry.Mute]). */
        MuteSwitch(Kind.AppSetting, "Mute all sound"),
        /** A workplace setup's own: its name, its OS, its windows and the press that opens them. */
        WorkplaceTitle(Kind.WorkplaceSetup, "Title"),
        WorkplaceOsChoice(Kind.WorkplaceSetup, "Operating system"),
        WorkplaceWindows(Kind.WorkplaceSetup, "Windows"),
        WorkplaceApply(Kind.WorkplaceSetup, "Apply"),
        WorkplaceNew(Kind.WorkplaceSetup, "New"),
        WorkplaceDuplicate(Kind.WorkplaceSetup, "Duplicate"),
        WorkplaceDelete(Kind.WorkplaceSetup, "Delete"),
        // User rule 2026-11-19: an md element's text, the elements it is associated with, and the kind's New / Duplicate / bin.
        MdText(Kind.Md, "Text"),
        MdAssociated(Kind.Md, "Associated with"),
        /**
         * User rule 2026-11-21: Claude Code opened on the md elements' folder, to be asked about the graph of md files
         * (the account's md folder, [MdDomain.folderFiles]).
         */
        MdAskClaude(Kind.Md, "Ask Claude Code"),
        MdNew(Kind.Md, "New"),
        MdDuplicate(Kind.Md, "Duplicate"),
        MdDelete(Kind.Md, "Delete"),
        // User 2027-01-01: an audio's name, its YouTube link, where it starts and ends, and the playlists it is in.
        AudioTitle(Kind.Audio, "Title"),
        AudioSource(Kind.Audio, "From YouTube"),
        AudioCut(Kind.Audio, "Start and end"),
        AudioListen(Kind.Audio, "Listen"),
        AudioPlaylists(Kind.Audio, "In the playlists"),
        AudioNew(Kind.Audio, "New"),
        AudioDuplicate(Kind.Audio, "Duplicate"),
        AudioDelete(Kind.Audio, "Delete"),
        // ...and a playlist's: its Play, what starts it, then what it plays and how.
        PlaylistPlay(Kind.Playlist, "Play"),
        PlaylistTitle(Kind.Playlist, "Title"),
        PlaylistAudios(Kind.Playlist, "Audios"),
        PlaylistRandom(Kind.Playlist, "Random order"),
        PlaylistEarbuds(Kind.Playlist, "Only with earbuds"),
        PlaylistNew(Kind.Playlist, "New"),
        PlaylistDuplicate(Kind.Playlist, "Duplicate"),
        PlaylistDelete(Kind.Playlist, "Delete"),
        /** User rule 2026-11-19: the bin of the added presence ratio target evolutions. */
        PresenceEvolutionDelete(Kind.PresenceEvolution, "Delete"),
        MinimumEvolutionDelete(Kind.MinimumEvolution, "Delete"),

        /** The volume of Claude Code's own sounds ([AppSettingEntry.ClaudeSounds]). */
        ClaudeSoundsVolume(Kind.AppSetting, "Claude Code sounds volume"),

        // User rule 2026-11-04: each control of the lateral menu, the one action of its setting
        // ([APP_SETTING_CONTROL_ACTIONS]), drawn by the menu's own code.
        LookAwayNowControl(Kind.AppSetting, "Look away now"),
        SwitchTaskControl(Kind.AppSetting, "Switch task"),
        SleepWorkControl(Kind.AppSetting, "Sleep / Work"),
        AwayControl(Kind.AppSetting, "Ping this time"),
        OnlineControl(Kind.AppSetting, "Online"),
        AutoScheduleControl(Kind.AppSetting, "Auto schedule"),
        RemindersControl(Kind.AppSetting, "Reminders"),
        ScreenBreaksControl(Kind.AppSetting, "Eye breaks"),
        CalendarDisplayControl(Kind.AppSetting, "Display"),
        PlanTimeLimitControl(Kind.AppSetting, "Allocated resources (q)"),
        MinimumTimeWeightControl(Kind.AppSetting, "Minimum time weight"),
        UserRulesControl(Kind.AppSetting, "Rules"),
        GeneratedScriptControl(Kind.AppSetting, "Generated script"),
        SupabaseUsageControl(Kind.AppSetting, "Supabase free tier"),
        MemoryLimitsControl(Kind.AppSetting, "Memory limits"),
        ServerControl(Kind.AppSetting, "Server"),
        PopupsFarFromBottomRightControl(Kind.AppSetting, "Pop-ups far from the bottom right"),
        /** User 2027-01-01: which devices say it is sleep time and close the app ([Bedtime]). */
        BedtimeControl(Kind.AppSetting, "Close the app at sleep time"),
        /** The user's modes ([AppSettingEntry.mode]), each a switch. */
        ModeIntensiveWhenScreenOnControl(Kind.AppSetting, "Mode \"high eye-strain when screen on\""),
        ModeReadingABookControl(Kind.AppSetting, "Mode \"reading a book\""),
        ModeLessIntensiveWhenScreenOnControl(Kind.AppSetting, "Mode \"light eye-strain when screen on\""),
        ModeLessIntensiveControl(Kind.AppSetting, "Mode \"light eye-strain\""),
        ModeInactivityControl(Kind.AppSetting, "Mode \"inactivity\""),
        /** User rule 2026-11-25: the default sub-tree's switch — applied to every new task or not. */
        DefaultSubtreeApplied(Kind.AppSetting, "Applied to new tasks"),
        /** User rule 2026-11-25: the default sub-tree's template, drawn as the task tree is (its window until that day). */
        DefaultSubtreeTree(Kind.AppSetting, "Template tree"),

        /**
         * User rule 2026-11-13: an added search configuration with no search configuration children ([settingOf]) shows
         * **its state for each window id** — every Search window open, and every one saved (a menu button's, the
         * "unfocused notif", a ▾ window that is open or holds a configuration of its own): [SearchWindowState].
         */
        ConfigurationStates(Kind.SearchConfiguration, "State in each window"),
        /**
         * User rule 2026-11-25: an added search configuration's **state in each context** ([ContextDomain.groups]): the
         * contexts grouped by its state, each group a context row (opening a window of those contexts, added) and a state
         * row, which changes it in every context of the group.
         */
        ConfigurationContextStates(Kind.SearchConfiguration, "State in each context"),
        /**
         * User rule 2026-11-25: an added menu entry's **default presences** — the contexts whose "Entries, in order"
         * ([Config.entries]) names it, and those that could ([ContextDomain.presences]).
         */
        OptionPresences(Kind.Option, "Default presences"),

        /**
         * User rule 2026-11-13: an ACTION added to the actions section's own list ([Kind.Action]) shows **its contexts and
         * states** — the elements it acts on, gathered by the state it has for them ([actionContexts]): each context the
         * elements sharing one state, and under it that state, the very action as their own actions section shows it.
         */
        ActionContexts(Kind.Action, "Contexts and states"),
    }

    /**
     * User rule 2026-11-13: **the contexts of [action] over [members]** — *"if the same state … is set the same for the
     * task elements A, B and C, then the context element will have the values A, B and C"*: the elements gathered by the
     * state the action has for them ([actionStateOf]), in the list's order, a context standing where its first element does.
     */
    fun actionContexts(state: SchedulerState, action: AddedAction, members: List<Result>): List<List<Result>> {
        // "Fulfilled by" over every task: the holders read once, not a scan of the tasks per task.
        if (action == AddedAction.TaskFulfilledBy) {
            val holders = HashMap<TaskId, MutableMap<TaskId, Double>>()
            for (holder in state.tasks.values) for ((target, fraction) in holder.fulfilment) holders.getOrPut(target) { HashMap() }[holder.id] = fraction
            return members.groupBy { m -> (m as? TaskResult)?.let { holders[it.taskId].orEmpty() } ?: keyOf(m) }.values.toList()
        }
        return members.groupBy { actionStateOf(state, action, it) }.values.toList()
    }

    /**
     * What [action] holds for [row], as far as telling two elements apart goes — equal for the elements a context gathers
     * ([actionContexts]). "Parents": the element's parents. An action about a set as such ([isSetAction]) has one state
     * for them all. An element's own configuration is read off the element ([ownActionState]); what is not read there is
     * taken to differ from one element to the next — each its own context.
     */
    fun actionStateOf(state: SchedulerState, action: AddedAction, row: Result): Any =
        when {
            action == AddedAction.ElementParents -> ElementTree.parentsOf(state, keyOf(row)).toSet()
            action == AddedAction.ElementMd -> MdDomain.associatedWith(state, keyOf(row)).mapTo(HashSet()) { it.id }
            isSetAction(action) -> Unit
            else -> ownActionState(state, action, row) ?: keyOf(row)
        }

    /** A task's resilience as the scheduler reads it: the editable kinds it overrides to other than their default. */
    private fun effectiveResilience(overrides: Map<String, Double>): Map<String, Double> =
        overrides.filter { (k, v) -> PeriodKinds.isResilienceEditable(k) && PeriodKinds.clamp(v) != PeriodKinds.defaultResilience(k) }
            .mapValues { PeriodKinds.clamp(it.value) }

    /**
     * Anomaly 2026-11-14 (*"'Contexts and states' groups elements only for 'Parents'; other actions show one context per
     * element"*): **what [action] holds for [row], read off the element** — the very value its control shows, so two
     * elements holding the same one are one context. Null where it is not read here: an action that SHOWS the element (its
     * run, its progression, its paths, its children, a log entry's text) differs from one element to the next by what it
     * is, and an action whose state is not listed below stays one context per element — gathering two elements that
     * differ would show one's state as the other's.
     */
    private fun ownActionState(state: SchedulerState, action: AddedAction, row: Result): Any? {
        val id = (row as? ItemResult)?.id
        val task = (row as? TaskResult)?.let { state.tasks[it.taskId] }
        // User 2026-12-16: a "New …" row holds its default configuration's values ([defaultOf]).
        val made = defaultOf(state, row)
        fun alarm() = made as? org.example.project.scheduler.model.AlarmEntry ?: state.alarms.firstOrNull { it.id == id }
        fun timer() = made as? org.example.project.scheduler.model.TimerEntry ?: state.timers.firstOrNull { it.id == id }
        fun quota() = made as? org.example.project.scheduler.model.QuotaEntry ?: state.quotas.firstOrNull { it.id == id }
        fun chore() = made as? org.example.project.scheduler.model.ChoreEntry ?: state.chores.firstOrNull { it.id.ifEmpty { it.title } == id }
        // A "New alarm" / "New reminder" row's time is when a new one is set ([NewElementTimes]), not a time of day.
        if (made != null && action == AddedAction.AlarmTime) return state.newAlarmTimes
        if (made != null && action == AddedAction.ReminderTime) return state.newReminderTimes
        fun category() = id?.let { state.categoryById(CategoryId(it)) }
        return when (action) {
            // A "New …" row's, as it follows its default ([ElementDefaults]).
            AddedAction.ElementAssociations -> ElementDefaults.associationsOf(state, keyOf(row))
            AddedAction.ElementAssociatedIn -> Associations.having(state, keyOf(row))
            AddedAction.ElementTitledLists -> ElementLists.of(state, keyOf(row)).map { it.title to it.members.toSet() }
            AddedAction.ElementDisplayMode -> ElementDisplayModes.modeOf(state, keyOf(row))
            AddedAction.ElementAllCategories -> ElementCategories.of(state, keyOf(row)).toSet()
            AddedAction.ElementSubList -> ElementCategories.besides(state, keyOf(row)).toSet()
            AddedAction.ElementQuickAdd -> GraphFormulas.directChildren(state, keyOf(row)).toSet()
            AddedAction.ElementNever -> GraphRules.listsOf(keyOf(row)).map { (of, kind) -> GraphRules.of(state, of, kind).toSet() }
            AddedAction.ElementInCategory -> ElementCategories.membersOf(state, keyOf(row)).toSet()
            AddedAction.ElementPriority -> ElementPriorities.of(state, keyOf(row))
            AddedAction.ElementTimers -> timersOf(state, keyOf(row)).toSet()
            // A command with nothing to read: the same for every element it is offered for.
            AddedAction.TaskEdit, AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar, AddedAction.PeriodTaskSearch,
            AddedAction.WorkplaceApply, AddedAction.MdAskClaude, AddedAction.AudioListen, AddedAction.PlaylistPlay -> Unit
            AddedAction.TaskStartNow -> (row as? TaskResult)?.let { SchedulerDomain.isPlaceableTask(state, it.taskId) }
            AddedAction.TaskMinimumTime -> task?.minimumMinutes
            // What the scheduler reads ([PeriodKinds.resilienceFor]): an override at its kind's default is no difference.
            AddedAction.TaskResilience -> task?.let { effectiveResilience(it.resilience) }
            AddedAction.TaskScheduleUnit -> task?.scheduleUnit
            AddedAction.MdText -> state.mdElements.firstOrNull { it.id == id && row.kind == Kind.Md }?.text
            AddedAction.TaskPresenceFormula -> task?.let { t -> PresenceEvolutions.involving(state, listOf(t.id)).map { it.id }.toSet() }
            AddedAction.TaskMinimumFormula -> task?.let { t -> PresenceEvolutions.involving(state, listOf(t.id), EvolutionTarget.Minimum).map { it.id }.toSet() }
            AddedAction.TaskTreeName -> treeRootsOf(listOf(row)).map { state.tasks[it]?.title }
            AddedAction.AlarmTitle -> alarm()?.label
            AddedAction.AlarmOnOff -> alarm()?.enabled
            AddedAction.AlarmTime -> alarm()?.let { it.timeOfDayMinutes to it.onlyOnEpochDay }
            AddedAction.AlarmDays -> alarm()?.days
            AddedAction.AlarmRingsFor -> alarm()?.soundSeconds
            AddedAction.AlarmRepeat -> alarm()?.repeats
            AddedAction.AlarmAlert -> alarm()?.alert
            AddedAction.TimerTitle -> timer()?.label
            AddedAction.TimerDuration -> timer()?.durationSeconds
            AddedAction.TimerRingsFor -> timer()?.soundSeconds
            AddedAction.TimerBelowZero -> timer()?.goesNegative
            AddedAction.TimerAlert -> timer()?.alert
            AddedAction.ChronoTitle -> state.chronos.firstOrNull { it.id == id }?.label
            AddedAction.QuotaTitle -> quota()?.title
            AddedAction.QuotaAmount -> quota()?.let { it.amount to it.unit }
            AddedAction.QuotaLoop -> quota()?.let { listOf(it.startMillis, it.endMillis, it.repeats, it.endByDelta, it.repeatCount) }
            AddedAction.QuotaRestarts -> quota()?.renewals
            AddedAction.QuotaResilience -> quota()?.resilience
            AddedAction.QuotaMovesOn -> quota()?.movesOn
            AddedAction.QuotaStillOn -> quota()?.standsStillOn
            AddedAction.QuotaLoops -> quota()?.loops
            AddedAction.ReminderTitle -> chore()?.title
            AddedAction.ReminderEvery -> chore()?.let { listOf(it.spanDays, it.recurrenceUnit, it.daysFormula) }
            AddedAction.ReminderTime -> chore()?.timeOfDayMinutes
            AddedAction.ReminderConstraint -> chore()?.constrainedToReminderId
            AddedAction.ReminderAlert -> chore()?.alert
            AddedAction.CategoryName -> category()?.title
            AddedAction.CategoryRules -> category()?.rules
            AddedAction.CategoryKind -> category()?.kind
            AddedAction.PeriodDrawing -> id?.takeIf { row.kind == Kind.RestrictivePeriod }?.let { state.periodKindConfig.drawing(it) }
            // User rule 2026-12-09 (*"must be done for everything the user should be able to change"*, *"the user can change the
            // title of several 'quota' elements this way"*): every value an element holds that its row can change is read here,
            // so its row has the "every element's value" button ([hasValuePairs]) and its pairs give it ([actionStateWrites]).
            AddedAction.TaskName -> task?.title
            AddedAction.TaskFulfilment -> task?.fulfilment
            AddedAction.TaskFulfilledBy -> task?.let { t -> fulfilledByOf(state, t.id) }
            AddedAction.TaskInputs -> task?.inputValues
            AddedAction.CategoryQuotasProgressOn -> category()?.quotasProgressOn
            AddedAction.CategoryStopsQuotas -> category()?.stopsQuotas
            AddedAction.PeriodNotices -> id?.takeIf { row.kind == Kind.RestrictivePeriod }?.let { state.periodKindConfig.notices(it) }
            AddedAction.PeriodTellsTimeline -> id?.takeIf { row.kind == Kind.RestrictivePeriod }?.let { state.periodKindConfig.tellsTimeline(it) }
            AddedAction.PeriodGuidesBlinks -> id?.takeIf { isEyeBreak(row) }?.let { state.periodKindConfig.guidesBlinks(it) }
            AddedAction.WorkplaceTitle -> state.workplaceSetups.firstOrNull { it.id == id }?.title
            AddedAction.AudioTitle -> audioOf(state, row)?.title
            AddedAction.AudioSource -> audioOf(state, row)?.url
            AddedAction.AudioCut -> audioOf(state, row)?.let { it.startMillis to it.endMillis }
            AddedAction.AudioPlaylists -> audioOf(state, row)?.let { a -> state.playlists.filter { a.id in it.audioIds }.map { it.id }.toSet() }
            AddedAction.PlaylistTitle -> playlistOf(state, row)?.title
            AddedAction.PlaylistAudios -> playlistOf(state, row)?.audioIds
            AddedAction.PlaylistRandom -> playlistOf(state, row)?.random
            AddedAction.PlaylistEarbuds -> playlistOf(state, row)?.onlyWithEarbuds
            AddedAction.BedtimeControl -> state.bedtimeDevices
            AddedAction.WorkplaceOsChoice -> (made as? WorkplaceSetup ?: state.workplaceSetups.firstOrNull { it.id == id })?.os
            AddedAction.WorkplaceWindows -> (made as? WorkplaceSetup ?: state.workplaceSetups.firstOrNull { it.id == id })?.windows
            AddedAction.TaskNewCategories -> (made as? NewTaskDefaults)?.categoryIds
            AddedAction.MdAssociated -> state.mdElements.firstOrNull { it.id == id && row.kind == Kind.Md }?.of?.toSet()
            // User 2026-12-10 (*"The start button is a two state button, so the possible values should be only two"*; *"the
            // three states variable is computed from two variables (the start and reset button)"*): the value is the start
            // button's, running or stopped. Idle or paused is the reset button's, an action ([SELECTOR_ACTIONS]' way).
            AddedAction.TimerRun -> timer()?.let { runValue(it.running) }
            // When it ends (it would end, not running), to the second: two timers ending together share it.
            AddedAction.TimerEnds -> timer()?.let { TimerDomain.endMomentMillis(it, org.example.project.time.SystemAppClock.nowMillis()) / 1000L }
            AddedAction.TimerElapsed -> timer()?.let { TimerDomain.elapsedMillis(it, org.example.project.time.SystemAppClock.nowMillis()) / 1000L }
            AddedAction.TimerCountdownHours, AddedAction.TimerCountdownMinutes, AddedAction.TimerCountdownSeconds ->
                timer()?.let { countdownComponent(it, countdownFieldOf(action)!!, org.example.project.time.SystemAppClock.nowMillis()) }
            AddedAction.ChronoRun -> state.chronos.firstOrNull { it.id == id }?.let { runValue(it.running) }
            else -> null
        }
    }

    /**
     * What a run holds as a value ([ownActionState]): its start button's two states, [RUN_RUNNING] or [RUN_STOPPED] (user
     * 2026-12-10). Idle and paused are both stopped: telling them apart is the reset button's, an action.
     */
    private fun runValue(running: Boolean): String = if (running) RUN_RUNNING else RUN_STOPPED

    /** The countdown field an action is the value of ([AddedAction.TimerCountdownMinutes]…); null: none. */
    fun countdownFieldOf(action: AddedAction): TimerDomain.TimerField? =
        when (action) {
            AddedAction.TimerCountdownHours -> TimerDomain.TimerField.HOURS
            AddedAction.TimerCountdownMinutes -> TimerDomain.TimerField.MINUTES
            AddedAction.TimerCountdownSeconds -> TimerDomain.TimerField.SECONDS
            else -> null
        }

    /** The value a countdown [field] is ([countdownFieldOf]'s inverse). */
    fun countdownActionOf(field: TimerDomain.TimerField): AddedAction =
        when (field) {
            TimerDomain.TimerField.HOURS -> AddedAction.TimerCountdownHours
            TimerDomain.TimerField.MINUTES -> AddedAction.TimerCountdownMinutes
            TimerDomain.TimerField.SECONDS -> AddedAction.TimerCountdownSeconds
        }

    /** What [timer]'s countdown [field] shows at [nowMillis], signed below zero (`−0:05:10`'s minutes are −5). */
    fun countdownComponent(timer: org.example.project.scheduler.model.TimerEntry, field: TimerDomain.TimerField, nowMillis: Long): Int {
        val shown = TimerDomain.countdownOf(timer.remainingAtMillis(nowMillis))
        return if (shown.negative) -shown.component(field) else shown.component(field)
    }

    /** The two values of a run ([runValue]). */
    const val RUN_RUNNING: String = "running"
    const val RUN_STOPPED: String = "stopped"

    /**
     * **What a pair's row says of the value its elements share**: [actionValueText], but a run's two states ([runValue]) —
     * "paused, 5:00 left" said of a pair of stopped timers would name one of them.
     */
    fun pairValueText(state: SchedulerState, action: AddedAction, row: Result): String? =
        when (action) {
            AddedAction.TimerRun, AddedAction.ChronoRun -> ownActionState(state, action, row) as? String
            else -> actionValueText(state, action, row)
        }

    /** The tasks that count [taskId] towards their fulfilment, each with its fraction: what "Fulfilled by" holds for it. */
    private fun fulfilledByOf(state: SchedulerState, taskId: TaskId): Map<TaskId, Double> =
        state.tasks.values.mapNotNull { holder -> holder.fulfilment[taskId]?.let { holder.id to it } }.toMap()

    /**
     * User rule 2026-12-09: **the actions about any element whose value each element holds of its own** — its parents, its
     * notes. Their pairs gather every element of the account ([CONTEXT_KINDS]), never a kind's, and have no "no state" pair:
     * every element holds one.
     */
    val ANY_ELEMENT_VALUE_ACTIONS: Set<AddedAction> by lazy { setOf(AddedAction.ElementParents, AddedAction.ElementMd, AddedAction.ElementDisplayMode, AddedAction.ElementAssociations, AddedAction.ElementAssociatedIn, AddedAction.ElementTitledLists, AddedAction.ElementAllCategories, AddedAction.ElementSubList, AddedAction.ElementQuickAdd, AddedAction.ElementNever, AddedAction.ElementInCategory, AddedAction.ElementPriority, AddedAction.ElementTimers) }

    /** The timers associated with the element [key], by key: what its "Timers" row holds ([AddedAction.ElementTimers]). */
    fun timersOf(state: SchedulerState, key: String): List<String> = Associations.either(state, key).filter { it.startsWith(Kind.Timer.name + "/") }

    /** What makes [timers] the ones associated with [key]: a new one put in its list, one taken out no longer in either's. */
    fun timersIntents(state: SchedulerState, key: String, timers: Collection<String>): List<SchedulerIntent> {
        val now = timersOf(state, key).toSet()
        val wanted = timers.toSet() - key
        val less = now - wanted
        return listOfNotNull(
            SchedulerIntent.Dissociate(key, less.toList()).takeIf { less.isNotEmpty() },
            SchedulerIntent.SetAssociated(key, (Associations.of(state, key) - less + (wanted - now)).toList()).takeIf { (wanted - now).isNotEmpty() },
        )
    }

    /**
     * User rule 2026-11-27 (*"I want the app to easily get the user any info they want"*, the example *"for any row, the user
     * wants to see its state everywhere in the app"*, handed to Claude Code by a deep copy): **what [action] holds for [row],
     * as the text a row says beside its title and a deep copy writes** — the one funnel for it: an element's deep copy
     * ([elementsCopyText]), an action row's ([actionRowValues]) and a context-state pair's state all read it here, never a
     * copy of their own. Null where there is nothing to say: a command, a title (the row's name says it already), or an
     * action whose state is not read off the element.
     */
    fun actionValueText(
        state: SchedulerState,
        action: AddedAction,
        row: Result,
        nowMillis: Long = org.example.project.time.SystemAppClock.nowMillis(),
    ): String? {
        val id = (row as? ItemResult)?.id
        fun names(keys: Collection<String>): String =
            if (keys.isEmpty()) "none"
            else resolve(state, keys.toList(), { emptyMap() }).joinToString(", ") { it.name.ifBlank { keyOf(it) } }
        return when (action) {
            AddedAction.ElementParents -> names(ElementTree.parentsOf(state, keyOf(row)))
            AddedAction.ElementDisplayMode -> ElementDisplayModes.modeOf(state, keyOf(row)).label
            AddedAction.ElementAllCategories -> names(ElementCategories.of(state, keyOf(row)))
            AddedAction.ElementSubList -> names(ElementCategories.besides(state, keyOf(row)))
            AddedAction.ElementQuickAdd -> names(GraphFormulas.directChildren(state, keyOf(row)))
            AddedAction.ElementNever -> if (GraphFormulas.rest(state, keyOf(row)).isNotEmpty()) GraphFormulas.Names(state).write(GraphFormulas.of(state, keyOf(row))) else
                "never above: " + names(GraphRules.of(state, keyOf(row), GraphRule.Kind.AntiCategory)) + "; never below: " + names(GraphRules.of(state, keyOf(row), GraphRule.Kind.AntiSub)) +
                    (if (GraphRules.listsOf(keyOf(row)).any { (of, kind) -> of != keyOf(row) && GraphRules.of(state, of, kind).isNotEmpty() }) "; and those described" else "") +
                    if (GraphRules.allowsOthers(state, keyOf(row))) "; others allowed below" +
                        (if (GraphRules.CHARACTERISTICS.any { GraphRules.of(state, keyOf(row), it).isNotEmpty() }) " that match its characteristics" else "") else ""
            AddedAction.ElementInCategory -> names(ElementCategories.membersOf(state, keyOf(row)))
            AddedAction.ElementPriority -> formatNumber(ElementPriorities.of(state, keyOf(row)) * 100.0) + " %"
            AddedAction.ElementTimers -> names(timersOf(state, keyOf(row)))
            AddedAction.ElementAssociations -> names(ElementDefaults.associationsOf(state, keyOf(row)))
            AddedAction.ElementAssociatedIn -> names(Associations.having(state, keyOf(row)))
            AddedAction.ElementTitledLists -> ElementLists.of(state, keyOf(row)).let { lists ->
                if (lists.isEmpty()) "none" else lists.joinToString("; ") { it.title.ifBlank { UNTITLED_LIST } + ": " + names(it.members) }
            }
            AddedAction.ElementMd -> MdDomain.associatedWith(state, keyOf(row)).takeIf { it.isNotEmpty() }
                ?.joinToString(", ") { md -> md.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: md.id }
            AddedAction.AlarmTitle, AddedAction.TimerTitle, AddedAction.ChronoTitle, AddedAction.QuotaTitle,
            AddedAction.ReminderTitle, AddedAction.CategoryName, AddedAction.WorkplaceTitle, AddedAction.AudioTitle, AddedAction.PlaylistTitle -> null
            AddedAction.AudioCut -> audioOf(state, row)?.let { AudioDomain.formatPosition(it.startMillis) + " → " + (it.endMillis?.let(AudioDomain::formatPosition) ?: "the end") }
            AddedAction.AudioPlaylists -> audioOf(state, row)?.let { a ->
                state.playlists.filter { a.id in it.audioIds }.joinToString(", ") { it.title.ifBlank { "Playlist" } }.ifEmpty { "none" }
            }
            AddedAction.PlaylistAudios -> playlistOf(state, row)?.let { p ->
                p.audioIds.mapNotNull { a -> state.audios.firstOrNull { it.id == a } }.joinToString(", ") { it.title.ifBlank { "Audio" } }.ifEmpty { "none" }
            }
            AddedAction.TaskFulfilment, AddedAction.TaskFulfilledBy -> (ownActionState(state, action, row) as? Map<*, *>)?.let { m ->
                if (m.isEmpty()) "none"
                else m.entries.joinToString(", ") { (k, v) -> (state.tasks[k as TaskId]?.title ?: k.value) + ": " + formatNumber(v as Double) }
            }
            AddedAction.CategoryQuotasProgressOn -> state.categoryById(CategoryId(id ?: ""))?.quotasProgressOn
                ?.let { ids -> if (ids.isEmpty()) "whatever is done" else ids.joinToString(", ") { state.categoryById(it)?.title ?: it.value } }
            AddedAction.QuotaMovesOn -> state.quotas.firstOrNull { it.id == id }?.let { quotaLooksText(it.movesOn) ?: "whatever is there" }
            AddedAction.QuotaStillOn -> state.quotas.firstOrNull { it.id == id }?.let { quotaLooksText(it.standsStillOn) ?: "nothing" }
            AddedAction.CategoryStopsQuotas -> state.categoryById(CategoryId(id ?: ""))?.stopsQuotas
                ?.let { ids -> ids.mapNotNull { q -> state.quotas.firstOrNull { it.id == q }?.title }.joinToString(", ").ifEmpty { "none" } }
            AddedAction.PeriodNotices -> id?.takeIf { row.kind == Kind.RestrictivePeriod }
                ?.let { k -> state.periodKindConfig.notices(k).let { if (it.isEmpty()) "none" else it.joinToString(", ") { lead -> durationText(lead) + " before" } } }
            AddedAction.WorkplaceWindows -> state.workplaceSetups.firstOrNull { it.id == id }?.windows
                ?.joinToString("; ") { w -> w.app.name + ": " + w.tabs.filter { it.isNotBlank() }.ifEmpty { listOf("no folder") }.joinToString(", ") }
            AddedAction.MdAssociated -> state.mdElements.firstOrNull { it.id == id && row.kind == Kind.Md }?.of?.let(::names)
            AddedAction.TaskMinimumTime -> (row as? TaskResult)?.let { state.tasks[it.taskId] }?.let { "${it.minimumMinutes} min" }
            AddedAction.AlarmTime -> state.alarms.firstOrNull { it.id == id }?.let { a ->
                hhmm(a.timeOfDayMinutes) + (a.onlyOnEpochDay?.let { " on " + LocalDate.fromEpochDays(it.toInt()) } ?: "")
            }
            AddedAction.ReminderTime -> state.chores.firstOrNull { it.id.ifEmpty { it.title } == id }?.let { hhmm(it.timeOfDayMinutes) }
            AddedAction.AlarmRingsFor -> state.alarms.firstOrNull { it.id == id }?.let { "${it.soundSeconds} s" }
            AddedAction.TimerRingsFor -> state.timers.firstOrNull { it.id == id }?.let { "${it.soundSeconds} s" }
            AddedAction.TimerDuration -> state.timers.firstOrNull { it.id == id }?.let { durationText(it.durationSeconds * 1000L) }
            // Where it stands now (what the row shows first, [LEADING_ACTIONS]): read at the state's own instant.
            AddedAction.TimerRun -> state.timers.firstOrNull { it.id == id }?.let { t ->
                val left = t.endsAtMillis?.let { it - nowMillis } ?: t.remainingMillis ?: (t.durationSeconds * 1000L)
                (if (t.endsAtMillis != null) "running" else if (t.remainingMillis != null) "paused" else "idle") + ", " + durationText(left) + " left"
            }
            AddedAction.TimerElapsed -> state.timers.firstOrNull { it.id == id }?.let { t -> durationText(TimerDomain.elapsedMillis(t, nowMillis)) + " elapsed" }
            AddedAction.TimerCountdownHours, AddedAction.TimerCountdownMinutes, AddedAction.TimerCountdownSeconds ->
                state.timers.firstOrNull { it.id == id }?.let { t ->
                    val field = countdownFieldOf(action)!!
                    countdownComponent(t, field, nowMillis).toString() + when (field) {
                        TimerDomain.TimerField.HOURS -> " h"
                        TimerDomain.TimerField.MINUTES -> " min"
                        TimerDomain.TimerField.SECONDS -> " s"
                    }
                }
            AddedAction.TimerEnds -> state.timers.firstOrNull { it.id == id }?.let { t ->
                (if (t.endsAtMillis != null) "ends " else "would end ") + factTime(TimerDomain.endMomentMillis(t, nowMillis), TimeZone.currentSystemDefault())
            }
            AddedAction.ChronoRun -> state.chronos.firstOrNull { it.id == id }?.let { c ->
                val count = c.bankedMillis + (c.startedAtMillis?.let { nowMillis - it } ?: 0L)
                (if (c.running) "running" else if (c.paused) "paused" else "idle") + ", " + durationText(count)
            }
            AddedAction.ReminderEvery -> state.chores.firstOrNull { it.id.ifEmpty { it.title } == id }?.let { reminderDetail(it).substringBefore(" · ") }
            AddedAction.MdText -> state.mdElements.firstOrNull { it.id == id && row.kind == Kind.Md }?.text
            AddedAction.TaskPresenceFormula, AddedAction.TaskMinimumFormula ->
                (ownActionState(state, action, row) as? Set<*>)?.let { ids -> names(ids.map { "${if (action == AddedAction.TaskPresenceFormula) Kind.PresenceEvolution else Kind.MinimumEvolution}/$it" }) }
            AddedAction.ReminderConstraint -> state.chores.firstOrNull { it.id.ifEmpty { it.title } == id }
                ?.constrainedToReminderId?.takeIf { it.isNotEmpty() }?.let { names(listOf("${Kind.Reminder}/$it")) } ?: "none"
            else -> ownActionState(state, action, row)?.takeIf { it != Unit }?.let(::valueText)
        }
    }

    /**
     * [actionValueText] of every element of [members]: one value where they all hold it (the row says it beside its title),
     * else each element's name and value (rows under it). Empty where no element has one.
     */
    fun actionRowValues(state: SchedulerState, action: AddedAction, members: List<Result>): List<Pair<String, String>> {
        val now = org.example.project.time.SystemAppClock.nowMillis()
        val values = members.mapNotNull { m -> actionValueText(state, action, m, now)?.let { m.name to it } }
        if (values.isEmpty()) return emptyList()
        return if (values.size == members.size && values.map { it.second }.distinct().size == 1) listOf("" to values.first().second) else values
    }

    /** A value read off an element ([ownActionState]) as text: a switch on/off, a list or a map its items, a pair both. */
    fun valueText(value: Any?): String = when (value) {
        null -> "none"
        is Boolean -> if (value) "on" else "off"
        is String -> value.ifEmpty { "none" }
        is Enum<*> -> value.name
        is Double -> formatNumber(value)
        is Map<*, *> -> if (value.isEmpty()) "none" else value.entries.joinToString(", ") { (k, v) -> "${valueText(k)}: ${valueText(v)}" }
        is Collection<*> -> if (value.isEmpty()) "none" else value.joinToString(", ") { valueText(it) }
        is Pair<*, *> -> listOfNotNull(value.first, value.second).joinToString(" ") { valueText(it) }
        is WindowSize -> value.text
        else -> value.toString()
    }

    private fun durationText(millis: Long): String {
        val negative = millis < 0
        var s = kotlin.math.abs(millis) / 1000
        val h = s / 3600; s %= 3600
        val m = s / 60; s %= 60
        val text = (if (h > 0) "${h}h " else "") + (if (h > 0 || m > 0) "${m}min " else "") + "${s}s"
        return if (negative) "-$text" else text
    }

    /** One write of a context-state's state ([contextPairsOutcome]): [command] over the elements [to]. */
    data class StateWrite(val to: List<Result>, val command: AddedCommand)

    /**
     * User rule 2026-11-27 (*"When clicking the 'contexts' field, the added elements list represent all the contexts of this
     * pair. If the user changes it, then it is … a question of what are the contexts of this pair, which are now changed"*):
     * **[to] given the state [action] holds for [from]** — the inverse of [actionStateOf], one case per action it reads
     * ([ownActionState]), through the commands the action's own editor writes with ([addedIntents]). Null where no state
     * can be given: one that SHOWS the element (each its own), or one not written field by field here.
     */
    /**
     * User 2026-12-16: **the default configuration a "New …" row of level 1 holds** — the element a new one is made from —
     * so its values are read and given as an element's; null for any other row.
     */
    private fun defaultOf(state: SchedulerState, row: Result): Any? {
        if (row.kind != Kind.Creation || row !is ItemResult) return null
        return when (row.id.substringBefore('@')) {
            Kind.Alarm.name -> state.newAlarmDefaults
            Kind.Timer.name -> state.newTimerDefaults
            Kind.Quota.name -> state.newQuotaDefaults
            Kind.Reminder.name -> state.newReminderDefaults
            Kind.WorkplaceSetup.name -> state.newWorkplaceDefaults
            Kind.Task.name -> state.newTaskDefaults
            else -> null
        }
    }

    fun actionStateWrites(state: SchedulerState, action: AddedAction, from: Result, to: List<Result>): List<StateWrite>? {
        if (to.isEmpty()) return emptyList()
        val id = (from as? ItemResult)?.id
        val task = (from as? TaskResult)?.let { state.tasks[it.taskId] }
        val made = defaultOf(state, from)
        val alarm = made as? org.example.project.scheduler.model.AlarmEntry ?: state.alarms.firstOrNull { it.id == id }
        val timer = made as? org.example.project.scheduler.model.TimerEntry ?: state.timers.firstOrNull { it.id == id }
        val quota = made as? org.example.project.scheduler.model.QuotaEntry ?: state.quotas.firstOrNull { it.id == id }
        val chore = made as? org.example.project.scheduler.model.ChoreEntry ?: state.chores.firstOrNull { it.id.ifEmpty { it.title } == id }
        val category = id?.let { state.categoryById(CategoryId(it)) }
        fun one(command: AddedCommand) = listOf(StateWrite(to, command))
        // A "New …" row is its default configuration, named so by the commands that edit one ([DEFAULT_CONFIGURATION_ID]).
        fun ids() = to.mapNotNull { t -> (t as? ItemResult)?.let { if (t.kind == Kind.Creation) DEFAULT_CONFIGURATION_ID else it.id } }
        val workplace = made as? WorkplaceSetup ?: state.workplaceSetups.firstOrNull { it.id == id }
        // A "New workplace setup" target is its default configuration ([workplaceEdits]).
        fun workplaceIds() = to.mapNotNullTo(HashSet()) { t -> (t as? ItemResult)?.id?.let { if (t.kind == Kind.Creation) DEFAULT_CONFIGURATION_ID else it } }
        fun titles(kind: Kind, title: String?) = title?.let { t -> one(AddedCommand.Titles(kind, ids().associateWith { t })) }
        fun audios(change: (AudioElement) -> AudioElement): List<StateWrite> {
            val targets = ids().toSet()
            return one(AddedCommand.OnState { st -> listOf(SchedulerIntent.SetAudios(st.audios.map { if (it.id in targets) change(it) else it })) })
        }
        fun playlists(change: (PlaylistElement) -> PlaylistElement): List<StateWrite> {
            val targets = ids().toSet()
            return one(AddedCommand.OnState { st -> listOf(SchedulerIntent.SetPlaylists(st.playlists.map { if (it.id in targets) change(it) else it })) })
        }
        fun alarms(change: (org.example.project.scheduler.model.AlarmEntry) -> org.example.project.scheduler.model.AlarmEntry) =
            one(AddedCommand.AlarmsEdit(change = change))
        fun timers(change: (org.example.project.scheduler.model.TimerEntry) -> org.example.project.scheduler.model.TimerEntry) =
            one(AddedCommand.TimersEdit(change = change))
        fun reminders(change: (org.example.project.scheduler.model.ChoreEntry) -> org.example.project.scheduler.model.ChoreEntry) =
            one(AddedCommand.RemindersEdit(change))
        fun quotas(change: (org.example.project.scheduler.model.QuotaEntry) -> org.example.project.scheduler.model.QuotaEntry): List<StateWrite> {
            val targets = ids().toSet()
            return one(AddedCommand.Raw(SchedulerIntent.SetQuotas(state.quotas.map { q -> if (q.id in targets) change(q) else q }))) +
                // A "New quota" row among them: its default configuration given the value too.
                to.filter { it.kind == Kind.Creation && (it as? ItemResult)?.id?.substringBefore('@') == Kind.Quota.name }.map {
                    StateWrite(listOf(it), AddedCommand.OnState { s -> listOf(SchedulerIntent.SetNewQuotaDefaults(NewElementDefaults.quotaDefaults(change(s.newQuotaDefaults)))) })
                }
        }
        // When a new alarm / reminder is set, given to another level of the default; an element has no such rule.
        if (made != null && (action == AddedAction.AlarmTime || action == AddedAction.ReminderTime)) {
            val alarm = action == AddedAction.AlarmTime
            val times = if (alarm) state.newAlarmTimes else state.newReminderTimes
            return to.filter { it.kind == Kind.Creation }.map {
                StateWrite(listOf(it), AddedCommand.OnState { listOf(if (alarm) SchedulerIntent.SetNewAlarmTimes(times) else SchedulerIntent.SetNewReminderTimes(times)) })
            }
        }
        return when (action) {
            // Every element holds the same: nothing to give.
            AddedAction.TaskEdit, AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar, AddedAction.PeriodTaskSearch,
            AddedAction.WorkplaceApply, AddedAction.MdAskClaude -> emptyList()
            AddedAction.ElementParents -> {
                val parents = ElementTree.parentsOf(state, keyOf(from)).toSet()
                to.flatMap { t ->
                    val own = ElementTree.parentsOf(state, keyOf(t)).toSet()
                    (parents - own).map { StateWrite(listOf(t), AddedCommand.ElementParent(it, on = true)) } +
                        (own - parents).map { StateWrite(listOf(t), AddedCommand.ElementParent(it, on = false)) }
                }
            }
            AddedAction.TaskMinimumTime -> task?.let { one(AddedCommand.MinimumTime(it.minimumMinutes)) }
            // Every kind either side overrides, given [from]'s value as the scheduler reads it (EveryCombinationTest: a kind
            // only the target overrode kept it, the task read back in its own pair).
            AddedAction.TaskResilience -> task?.let { t ->
                val kinds = (t.resilience.keys + state.tasks.values.filter { taskKey(it.id) in to.map(::keyOf) }.flatMap { it.resilience.keys })
                    .filter(PeriodKinds::isResilienceEditable).distinct()
                kinds.map { k -> StateWrite(to, AddedCommand.Resilience(k, PeriodKinds.resilienceFor(t.resilience, k, t.id))) }
            }
            AddedAction.TaskScheduleUnit -> task?.let { one(AddedCommand.ScheduleUnit(it.scheduleUnit)) }
            AddedAction.TaskTreeName ->
                treeRootsOf(listOf(from)).mapNotNull { state.tasks[it]?.title }.distinct().singleOrNull()?.let { one(AddedCommand.TreeName(it)) }
            AddedAction.MdText -> state.mdElements.firstOrNull { it.id == id && from.kind == Kind.Md }?.text?.let { text ->
                ids().map { StateWrite(to, AddedCommand.MdSetText(it, text)) }
            }
            AddedAction.AlarmTitle -> titles(Kind.Alarm, alarm?.label)
            AddedAction.AlarmOnOff -> alarm?.let { one(AddedCommand.AlarmsOn(it.enabled)) }
            AddedAction.AlarmTime -> alarm?.let { a -> alarms { it.copy(timeOfDayMinutes = a.timeOfDayMinutes, onlyOnEpochDay = a.onlyOnEpochDay) } }
            AddedAction.AlarmDays -> alarm?.let { a -> alarms { it.copy(days = a.days) } }
            AddedAction.AlarmRingsFor -> alarm?.let { a -> alarms { it.copy(soundSeconds = a.soundSeconds) } }
            AddedAction.AlarmRepeat -> alarm?.let { a -> alarms { it.copy(repeats = a.repeats) } }
            AddedAction.AlarmAlert -> alarm?.let { a -> alarms { it.copy(alert = a.alert) } }
            AddedAction.TimerTitle -> titles(Kind.Timer, timer?.label)
            AddedAction.TimerDuration -> timer?.let { t -> timers { it.copy(durationSeconds = t.durationSeconds) } }
            AddedAction.TimerRingsFor -> timer?.let { t -> timers { it.copy(soundSeconds = t.soundSeconds) } }
            AddedAction.TimerBelowZero -> timer?.let { t -> timers { it.copy(goesNegative = t.goesNegative) } }
            AddedAction.TimerAlert -> timer?.let { t -> timers { it.copy(alert = t.alert) } }
            AddedAction.ChronoTitle -> titles(Kind.Chrono, state.chronos.firstOrNull { it.id == id }?.label)
            AddedAction.QuotaTitle -> titles(Kind.Quota, quota?.title)
            AddedAction.QuotaAmount -> quota?.let { q -> quotas { it.copy(amount = q.amount, unit = q.unit) } }
            AddedAction.QuotaLoop -> quota?.let { q ->
                quotas { it.copy(startMillis = q.startMillis, endMillis = q.endMillis, repeats = q.repeats, endByDelta = q.endByDelta, repeatCount = q.repeatCount) }
            }
            AddedAction.QuotaRestarts -> quota?.let { q -> quotas { it.copy(renewals = q.renewals) } }
            AddedAction.QuotaResilience -> quota?.let { q -> quotas { it.copy(resilience = q.resilience) } }
            AddedAction.QuotaMovesOn -> quota?.let { q -> quotas { it.copy(movesOn = q.movesOn) } }
            AddedAction.QuotaStillOn -> quota?.let { q -> quotas { it.copy(standsStillOn = q.standsStillOn) } }
            AddedAction.QuotaLoops -> quota?.let { q -> quotas { it.copy(loops = q.loops) } }
            AddedAction.ReminderTitle -> titles(Kind.Reminder, chore?.title)
            AddedAction.ReminderEvery -> chore?.let { c -> reminders { it.copy(spanDays = c.spanDays, recurrenceUnit = c.recurrenceUnit, daysFormula = c.daysFormula) } }
            AddedAction.ReminderTime -> chore?.let { c -> reminders { it.copy(timeOfDayMinutes = c.timeOfDayMinutes) } }
            AddedAction.ReminderConstraint -> chore?.let { c -> reminders { it.copy(constrainedToReminderId = c.constrainedToReminderId) } }
            AddedAction.ReminderAlert -> chore?.let { c -> reminders { it.copy(alert = c.alert) } }
            AddedAction.CategoryName -> category?.let { c -> ids().map { StateWrite(to, AddedCommand.Raw(SchedulerIntent.RenameCategory(CategoryId(it), c.title))) } }
            AddedAction.CategoryKind -> category?.let { c -> ids().map { StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetCategoryKind(CategoryId(it), c.kind))) } }
            AddedAction.PeriodDrawing -> id?.takeIf { from.kind == Kind.RestrictivePeriod }?.let { one(AddedCommand.Drawing(state.periodKindConfig.drawing(it))) }
            // User rule 2026-12-09: every value [ownActionState] reads is given here, through the intents its own editor writes.
            AddedAction.TaskName -> task?.let { t ->
                to.mapNotNull { (it as? TaskResult)?.taskId }.distinct().filter { state.tasks[it]?.title != t.title }
                    .map { StateWrite(to, AddedCommand.Raw(SchedulerIntent.RenameTask(it, t.title))) }
            }
            AddedAction.TaskFulfilment -> task?.let { t ->
                to.mapNotNull { (it as? TaskResult)?.let { r -> state.tasks[r.taskId] } }.flatMap { target ->
                    (t.fulfilment.keys + target.fulfilment.keys).filter { it != target.id }.distinct()
                        .filter { t.fulfilment[it] != target.fulfilment[it] }
                        .map { key -> StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(target.id, key, t.fulfilment[key]))) }
                }
            }
            AddedAction.TaskFulfilledBy -> task?.let { t ->
                val holders = fulfilledByOf(state, t.id)
                to.mapNotNull { (it as? TaskResult)?.taskId }.distinct().flatMap { target ->
                    val own = fulfilledByOf(state, target)
                    (holders.keys + own.keys).filter { it != target }.distinct().filter { holders[it] != own[it] }
                        .map { holder -> StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(holder, target, holders[holder]))) }
                }
            }
            AddedAction.TaskInputs -> task?.let { t ->
                to.mapNotNull { (it as? TaskResult)?.let { r -> state.tasks[r.taskId] } }.flatMap { target ->
                    (t.inputValues.keys + target.inputValues.keys).distinct().filter { t.inputValues[it] != target.inputValues[it] }
                        .map { name -> StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetTaskInput(listOf(target.id), name, t.inputValues[name]))) }
                }
            }
            AddedAction.CategoryQuotasProgressOn -> category?.let { c ->
                // A category never progresses on itself: it is left out of its own list.
                ids().map { target ->
                    StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetCategoryQuotasProgressOn(listOf(CategoryId(target)), c.quotasProgressOn.filter { it.value != target })))
                }
            }
            AddedAction.CategoryStopsQuotas -> category?.let { c ->
                ids().map { target -> StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetCategoryStopsQuotas(listOf(CategoryId(target)), c.stopsQuotas))) }
            }
            AddedAction.PeriodNotices -> id?.takeIf { from.kind == Kind.RestrictivePeriod }?.let { kind ->
                val notices = state.periodKindConfig.notices(kind)
                ids().map { StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetPeriodNotices(it, notices))) }
            }
            AddedAction.PeriodTellsTimeline -> id?.takeIf { from.kind == Kind.RestrictivePeriod }?.let { kind ->
                val tells = state.periodKindConfig.tellsTimeline(kind)
                ids().map { StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetPeriodTellsTimeline(it, tells))) }
            }
            AddedAction.PeriodGuidesBlinks -> id?.takeIf { isEyeBreak(from) }?.let { kind ->
                val guides = state.periodKindConfig.guidesBlinks(kind)
                to.filter(::isEyeBreak).mapNotNull { (it as? ItemResult)?.id }.distinct()
                    .map { StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetPeriodGuidesBlinks(it, guides))) }
            }
            AddedAction.WorkplaceTitle -> titles(Kind.WorkplaceSetup, state.workplaceSetups.firstOrNull { it.id == id }?.title)
            AddedAction.AudioTitle -> titles(Kind.Audio, audioOf(state, from)?.title)
            AddedAction.AudioSource -> audioOf(state, from)?.let { a -> audios { it.copy(url = a.url) } }
            AddedAction.AudioCut -> audioOf(state, from)?.let { a -> audios { it.copy(startMillis = a.startMillis, endMillis = a.endMillis) } }
            AddedAction.AudioPlaylists -> audioOf(state, from)?.let { a ->
                val targets = ids()
                one(AddedCommand.OnState { st ->
                    listOf(SchedulerIntent.SetPlaylists(st.playlists.map { p ->
                        p.copy(audioIds = if (a.id in p.audioIds) (p.audioIds + targets).distinct() else p.audioIds - targets.toSet())
                    }))
                })
            }
            AddedAction.PlaylistTitle -> titles(Kind.Playlist, playlistOf(state, from)?.title)
            AddedAction.PlaylistAudios -> playlistOf(state, from)?.let { p -> playlists { it.copy(audioIds = p.audioIds) } }
            AddedAction.PlaylistRandom -> playlistOf(state, from)?.let { p -> playlists { it.copy(random = p.random) } }
            AddedAction.PlaylistEarbuds -> playlistOf(state, from)?.let { p -> playlists { it.copy(onlyWithEarbuds = p.onlyWithEarbuds) } }
            // Computed on the state written ([AddedCommand.OnState]): a "New workplace setup" target keeps its other fields.
            AddedAction.WorkplaceOsChoice -> workplace?.let { s -> one(AddedCommand.OnState { st -> workplaceEdits(st, workplaceIds()) { it.copy(os = s.os) } }) }
            AddedAction.WorkplaceWindows -> workplace?.let { s -> one(AddedCommand.OnState { st -> workplaceEdits(st, workplaceIds()) { it.copy(windows = s.windows) } }) }
            // User 2026-12-16: a new task's categories, given from one level of its default configuration to another.
            AddedAction.TaskNewCategories -> (made as? NewTaskDefaults)?.categoryIds?.let { ids ->
                one(AddedCommand.OnState { st -> listOf(SchedulerIntent.SetNewTaskDefaults(st.newTaskDefaults.copy(categoryIds = ids))) })
            }
            AddedAction.MdAssociated -> state.mdElements.firstOrNull { it.id == id && from.kind == Kind.Md }?.let { md ->
                val targets = ids().toSet()
                val next = state.mdElements.map { if (it.id in targets) it.copy(of = md.of) else it }
                if (next == state.mdElements) emptyList() else one(AddedCommand.Raw(SchedulerIntent.SetMdElements(next)))
            }
            // How long it has run: each one's countdown moved by the difference (the "Ends" fields' own nudge), in its state.
            AddedAction.TimerElapsed -> timer?.let { t ->
                val now = org.example.project.time.SystemAppClock.nowMillis()
                val elapsed = TimerDomain.elapsedMillis(t, now) / 1000L
                state.timers.filter { it.id in ids().toSet() }.mapNotNull { target ->
                    // Longer than its run, for one that never goes below zero: not a value it can hold — said red.
                    if (!target.goesNegative && elapsed * 1000L > (target.runMillis ?: target.durationMillis)) return null
                    val delta = (TimerDomain.elapsedMillis(target, now) / 1000L - elapsed) * 1000L
                    if (delta == 0L) null else StateWrite(to, AddedCommand.Raw(SchedulerIntent.NudgeTimerRemaining(target.id, delta, now)))
                }
            }
            // User 2026-12-16: a countdown field's value, given as the field itself writes it (typed into each one's field).
            AddedAction.TimerCountdownHours, AddedAction.TimerCountdownMinutes, AddedAction.TimerCountdownSeconds -> timer?.let { t ->
                val now = org.example.project.time.SystemAppClock.nowMillis()
                val field = countdownFieldOf(action)!!
                val value = countdownComponent(t, field, now)
                state.timers.filter { it.id in ids().toSet() }.mapNotNull { target ->
                    // A field types a magnitude on the side of zero its countdown stands: a value on the other side is not one it
                    // can be given that way — said red.
                    if (value != 0 && (value < 0) != TimerDomain.countdownOf(target.remainingAtMillis(now)).negative) return null
                    if (countdownComponent(target, field, now) == value) null
                    else StateWrite(to, AddedCommand.Raw(SchedulerIntent.SetTimerCountdownField(target.id, field, kotlin.math.abs(value), now, null)))
                }
            }
            // When it ends: each moved to end then, in the state it is in (the "Ends" fields' own nudge).
            AddedAction.TimerEnds -> timer?.let { t ->
                val now = org.example.project.time.SystemAppClock.nowMillis()
                val end = TimerDomain.endMomentMillis(t, now) / 1000L * 1000L
                state.timers.filter { it.id in ids().toSet() }.mapNotNull { target ->
                    val delta = end - TimerDomain.endMomentMillis(target, now) / 1000L * 1000L
                    // An end already past, for one that never goes below zero: not a value it can hold — said red.
                    if (!target.goesNegative && delta != 0L && end <= now) return null
                    if (delta == 0L) null else StateWrite(to, AddedCommand.Raw(SchedulerIntent.NudgeTimerRemaining(target.id, delta, now)))
                }
            }
            // The start button's two states (user 2026-12-10), through the intents it writes: running starts or resumes one
            // stopped; stopped pauses one running and leaves an idle one idle.
            AddedAction.TimerRun -> timer?.let { t ->
                val now = org.example.project.time.SystemAppClock.nowMillis()
                state.timers.filter { it.id in ids().toSet() }.mapNotNull { target ->
                    when {
                        t.running && !target.running -> SchedulerIntent.StartTimer(target.id, now)
                        !t.running && target.running -> SchedulerIntent.PauseTimer(target.id, now)
                        else -> null
                    }?.let { StateWrite(to, AddedCommand.Raw(it)) }
                }
            }
            AddedAction.ChronoRun -> state.chronos.firstOrNull { it.id == id }?.let { c ->
                val now = org.example.project.time.SystemAppClock.nowMillis()
                state.chronos.filter { it.id in ids().toSet() }.mapNotNull { target ->
                    when {
                        c.running && !target.running -> SchedulerIntent.StartChrono(target.id, now)
                        !c.running && target.running -> SchedulerIntent.PauseChrono(target.id, now)
                        else -> null
                    }?.let { StateWrite(to, AddedCommand.Raw(it)) }
                }
            }
            // Its associations, given to each target (none with itself); the lists it is in, each target put in them; its own
            // titled lists, each target given its copies.
            AddedAction.ElementAssociations -> {
                val with = ElementDefaults.associationsOf(state, keyOf(from))
                to.map { t -> StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.SetAssociated(keyOf(t), (with - keyOf(t)).toList()))) }
            }
            AddedAction.ElementAssociatedIn -> {
                val having = Associations.having(state, keyOf(from))
                to.map { t -> StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.SetAssociatedIn(keyOf(t), (having - keyOf(t)).toList()))) }
            }
            AddedAction.ElementTitledLists -> {
                val lists = ElementLists.of(state, keyOf(from))
                to.map { t -> StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.SetElementLists(keyOf(t), ElementLists.copiedTo(lists, keyOf(t))))) }
            }
            // Its categories, given to each target; and each target put in its sub-list.
            AddedAction.ElementAllCategories -> {
                val of = ElementCategories.of(state, keyOf(from))
                to.map { t -> StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.SetElementCategories(keyOf(t), of - keyOf(t)))) }
            }
            AddedAction.ElementSubList ->
                one(AddedCommand.Raw(SchedulerIntent.SetCategorySubList(listOf(keyOf(from)), ElementCategories.besides(state, keyOf(from)) + keyOf(from) + to.map(::keyOf))))
            AddedAction.ElementQuickAdd -> to.flatMap { t -> GraphFormulas.directChildren(state, keyOf(from)).filter { it != keyOf(t) }.map { StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.QuickAddChild(it, keyOf(t)))) } }
            AddedAction.ElementNever -> GraphRules.listsOf(keyOf(from)).flatMapIndexed { i, (list, kind) ->
                val of = GraphRules.of(state, list, kind)
                to.map { t -> StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.SetGraphRules(GraphRules.listsOf(keyOf(t))[i].first, kind, of - keyOf(t)))) }
            }
            // What is in it, put in each target; its priority; its timers, each target's other associations kept.
            AddedAction.ElementInCategory -> {
                val members = ElementCategories.membersOf(state, keyOf(from))
                to.map { t -> StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.SetCategoryMembers(keyOf(t), members - keyOf(t)))) }
            }
            AddedAction.ElementPriority ->
                one(AddedCommand.Raw(SchedulerIntent.SetElementPriority(to.map(::keyOf), ElementPriorities.of(state, keyOf(from)))))
            AddedAction.ElementTimers -> {
                val timers = timersOf(state, keyOf(from))
                to.map { t -> StateWrite(listOf(t), AddedCommand.OnState { st -> timersIntents(st, keyOf(t), timers) }) }
            }
            // Its display mode, given to each target.
            AddedAction.ElementDisplayMode ->
                one(AddedCommand.Raw(SchedulerIntent.SetDisplayModes(to.map(::keyOf), ElementDisplayModes.modeOf(state, keyOf(from)))))
            // Its notes: each target is associated with the notes [from] is, and with no other.
            AddedAction.ElementMd -> {
                val notes = MdDomain.associatedWith(state, keyOf(from)).mapTo(HashSet()) { MdDomain.keyOf(it.id) }
                val lists = to.map(::keyOf).associateWith { Associations.of(state, it) }
                val next = state.mdElements.map { md ->
                    val key = MdDomain.keyOf(md.id)
                    val of = if (key in notes) md.of + lists.filter { (t, list) -> t !in md.of && t != key && key !in list }.keys else md.of.filter { it !in lists }
                    if (of == md.of) md else md.copy(of = of)
                }
                // …one a target has in its own list taken out of it.
                val apart = to.mapNotNull { t ->
                    val others = lists.getValue(keyOf(t)).filter { it.startsWith(Kind.Md.name + "/") && it !in notes }
                    if (others.isEmpty()) null else StateWrite(listOf(t), AddedCommand.Raw(SchedulerIntent.Dissociate(keyOf(t), others)))
                }
                (if (next == state.mdElements) emptyList() else one(AddedCommand.Raw(SchedulerIntent.SetMdElements(next)))) + apart
            }
            else -> if (isSetAction(action)) emptyList() else null
        }
    }

    /** What the pairs a "Contexts and states" is shown with ask of the account ([contextPairsOutcome]). */
    sealed interface PairsOutcome {
        /** They make no sense: [problem] says why, and nothing is written. */
        data class Problem(val problem: RowProblem) : PairsOutcome

        /** They make sense: [writes] give every moved context its pair's state (none: nothing moved). */
        data class Writes(val writes: List<StateWrite>) : PairsOutcome
    }

    /**
     * User rule 2026-11-27 (*"If the user changes it, then it is … a question of what are the contexts of this pair, which are
     * now changed. Of course if the change makes no sense (with a warning message in 'Contexts and states'), then the change
     * is not saved"*; the same day: written at once): **what the [pairs] a "Contexts and states" is shown with ask of the
     * account**, against the pairs the account holds ([derived], [actionContextPairs]: a pair of [pairs] at the same place
     * is that one, a later one is a new pair). [elements]: the action's kind's, by key; [others]: every other element (null
     * while not listed); [names]: what a warning calls a key. It makes no sense, and nothing is written, while an element is
     * in no pair ([contextsInNoPair]) or in two, one of the action's kind is in the "no state" pair or one of another kind in
     * a pair with a state, a new pair gathers elements holding different states, or a state cannot be given to what was
     * moved ([actionStateWrites]). Otherwise every element moved into a pair is given that pair's state.
     */
    fun contextPairsOutcome(
        state: SchedulerState,
        action: AddedAction,
        kind: Kind?,
        pairs: List<ContextPair>,
        derived: List<ContextPair>,
        elements: Map<String, Result>,
        others: List<String>?,
        names: (String) -> String,
    ): PairsOutcome {
        fun said(keys: List<String>): String =
            keys.take(3).joinToString(", ") { names(it) } + if (keys.size > 3) " and ${keys.size - 3} more" else ""
        fun problem(warning: String, why: String) = PairsOutcome.Problem(RowProblem(warning, why, PAIRS_MEANWHILE))
        fun be(keys: List<String>) = if (keys.size == 1) "is" else "are"
        val missing = contextsInNoPair(pairs, elements.keys.toList(), null)
        contextsIncompleteWarning(missing, names)?.let { return problem(it, "every ${kind?.label ?: "element"} has one value: each must be in a pair, and no pair holds the ones left out") }
        if (kind != null) {
            val foreign = pairs.filter { it.stated }.flatMap { it.keys.orEmpty() }.filter { it !in elements }.distinct()
            if (foreign.isNotEmpty()) return problem(
                "not possible: ${said(foreign)} ${be(foreign)} not ${kind.plural}",
                "${action.label} is a value of ${kind.plural} only: the other elements have none to be given",
            )
            val stateless = pairs.filter { !it.stated }.flatMap { it.keys.orEmpty() }.filter { it in elements }.distinct()
            if (stateless.isNotEmpty()) return problem("not possible: ${said(stateless)} cannot have no state", "every ${kind.label} holds a value")
        }
        val seen = HashSet<String>()
        val twice = pairs.flatMap { it.keys.orEmpty() }.filter { !seen.add(it) }.distinct()
        if (twice.isNotEmpty()) return problem("not possible: ${said(twice)} ${be(twice)} in two context-states", "an element holds one value, so it is in one pair")
        // An action about a set as such has nothing to give; one about any element ([ANY_ELEMENT_VALUE_ACTIONS]) gives its value.
        if (kind == null && action !in ANY_ELEMENT_VALUE_ACTIONS) return PairsOutcome.Writes(emptyList())
        val writes = ArrayList<StateWrite>()
        for ((index, pair) in pairs.withIndex()) {
            val members = pair.keys.orEmpty().mapNotNull { elements[it] }
            if (!pair.stated || members.isEmpty()) continue
            val before = derived.getOrNull(index)?.takeIf { it.stated }?.keys.orEmpty().mapNotNull { elements[it] }
            // The pair's state: what its elements held before; a new pair's, what its elements hold — one state.
            val from = before.firstOrNull() ?: members.first()
            val holds = actionStateOf(state, action, from)
            val moved = members.filter { actionStateOf(state, action, it) != holds }
            if (moved.isEmpty()) continue
            if (before.isEmpty()) {
                return problem(
                    "not possible: ${said(members.map(::keyOf))} hold different states in one context-state",
                    "a new pair takes its value from its elements: they must hold one value, or be put in a pair that holds one",
                )
            }
            // Elements holding another value and nothing written for them: a value that cannot be given, said red — never a
            // pair that silently stays as it was (EveryCombinationTest).
            writes += actionStateWrites(state, action, from, moved)?.takeIf { it.isNotEmpty() }
                ?: return problem(
                    "not possible: the state of ${names(keyOf(from))} cannot be given to ${said(moved.map(::keyOf))}",
                    when (action) {
                            AddedAction.ChronoRun -> "a chrono is paused once it has counted time: an idle one can be started, then paused"
                            AddedAction.TimerElapsed -> "a timer that does not go below zero cannot have run longer than its run"
                            AddedAction.TimerCountdownHours, AddedAction.TimerCountdownMinutes, AddedAction.TimerCountdownSeconds ->
                                "a countdown field is typed on the side of zero the countdown stands: one below zero cannot be given to one above it, nor the other way round"
                            AddedAction.TimerEnds -> "a timer that does not go below zero cannot end before now"
                            else -> "this value cannot be given to them"
                        },
                )
        }
        return PairsOutcome.Writes(writes)
    }

    /** The actions that show a Claude Code log entry, each one block per added entry. */
    val CLAUDE_ENTRY_ACTIONS: Set<AddedAction> by lazy {
        setOf(
            AddedAction.PromptText, AddedAction.PromptSession, AddedAction.AnswerText, AddedAction.AnswerPrompt,
            AddedAction.AnswerSession, AddedAction.ReasoningText, AddedAction.ReasoningPrompt, AddedAction.ReasoningSession,
        )
    }

    /**
     * The actions the Added elements configurations window lists, section by section — [configurations]'
     * rule: the general ones first, then one section per kind of [kinds] in the drop-down's order (and of
     * [onlyKinds] when given: the kinds the added list holds), each holding the actions whose label contains
     * [query]. An empty section is dropped.
     */
    fun addedActions(query: String, kinds: Set<Kind>, onlyKinds: Set<Kind>? = null): List<Pair<Kind?, List<AddedAction>>> =
        (listOf<Kind?>(null) + Kind.entries.filter { it in kinds && (onlyKinds == null || it in onlyKinds) })
            .mapNotNull { section ->
                val actions = AddedAction.entries.filter { it.section == section && it !in RETIRED_ACTIONS && it !in PART_ACTIONS && matchRank(it.label, query) != null }
                if (actions.isEmpty()) null else section to actions
            }

    /**
     * [sections] as offered over [state]: all of them, but over the default sub-tree's template drawn as a tree
     * ([SchedulerState.isDefaultSubtreeProjection]), whose only Search window is the one of a percentage: the weights it
     * opens on. The other actions are about the account's tasks, which an edit made in the template never reaches.
     */
    fun actionsOver(state: SchedulerState, sections: List<Pair<Kind?, List<AddedAction>>>): List<Pair<Kind?, List<AddedAction>>> =
        if (!state.isDefaultSubtreeProjection) sections
        else sections.filter { AddedAction.TaskPriorityWeights in it.second }.map { it.first to listOf(AddedAction.TaskPriorityWeights) }

    /**
     * **The groups in the order the top right section lists them** (user rule 2026-10-02): by the number of added
     * elements a group's actions apply to ([reachOf]), the most first. Stable, so groups reaching as many keep the
     * order [addedActions] gave them — "every element" first, then the drop-down's.
     */
    fun <T> sortedByReach(sections: List<Pair<Kind?, T>>, added: List<Result>): List<Pair<Kind?, T>> =
        sections.sortedByDescending { reachOf(it.first, added) }

    /** How many of [added] the actions of the group [kind] apply to: all of them for the general group (null). */
    /**
     * User rule 2026-10-08, an action kept as an item of the lateral menu: **whether [action] still has something to
     * act on** among the elements it was added with ([addedKeys]) as the account stands — one that is gone (a task
     * deleted, a timer removed) resolves to nothing, and the item is then greyed.
     */
    fun actionCanAct(state: SchedulerState, action: AddedAction, addedKeys: List<String>): Boolean =
        reachOf(action.section, resolve(state, addedKeys)) > 0

    fun reachOf(kind: Kind?, added: List<Result>): Int =
        added.count { kind == null || actionKindOf(it) == kind || it.kind == kind }

    /**
     * The kind whose actions apply to an added element (user rule 2026-10-03): its own — except an added **creation
     * row of a kind with something to offer through that kind's actions** ([ROW_ACTION_KINDS]), which is acted on as that
     * kind: the actions then edit what a new one starts with ([defaultConfigurationAdded]), or only make one.
     */
    fun actionKindOf(result: Result): Kind =
        if (result.kind == Kind.Creation && result is ItemResult) {
            ROW_ACTION_KINDS.firstOrNull { it.name == result.id.substringBefore('@') } ?: result.kind
        } else {
            result.kind
        }

    /**
     * The kinds whose creation row is acted on as them: those with a default configuration, and (user rule 2026-11-02, the
     * audit of the kinds) those with only their "New" to offer. A task tree and a window have no action of the kind.
     */
    private val ROW_ACTION_KINDS: List<Kind> =
        listOf(
            Kind.Quota, Kind.Shortcut, Kind.Alarm, Kind.Reminder, Kind.Timer, Kind.WorkplaceSetup,
            Kind.Task, Kind.Category, Kind.RestrictivePeriod, Kind.Chrono, Kind.Md, Kind.Audio, Kind.Playlist,
        )

    /** Whether the "New [kind]" creation row is among [added] — its default configuration is then being edited. */
    fun defaultConfigurationAdded(added: List<Result>, kind: Kind): Boolean =
        added.any { it.kind == Kind.Creation && it is ItemResult && it.id.substringBefore('@') == kind.name }

    /**
     * The actions of an added CREATION row: the ones that edit the kind's default configuration — the settings a new
     * element starts with — and **"New"**, which is what the row is for: it creates one from that default (taken out
     * with the others for an evening, 2026-10-04, and missed at once). Everything else of the kind's section
     * (Duplicate, Delete, where an element stands, what is particular to one of its loops) is about an element that
     * exists, and a creation row is not one.
     */
    val DEFAULT_CONFIGURATION_ACTIONS: Set<AddedAction> =
        setOf(
            AddedAction.QuotaNew, AddedAction.QuotaTitle, AddedAction.QuotaAmount, AddedAction.QuotaLoop,
            AddedAction.QuotaRestarts, AddedAction.QuotaResilience, AddedAction.QuotaMovesOn, AddedAction.QuotaStillOn,
            // User rule 2026-10-12: a timer's settings — what a new timer starts with ([SchedulerState.newTimerDefaults]),
            // edited in the group inside the timers' ([actionGroups]); it had a window of its own behind a button.
            AddedAction.TimerDuration, AddedAction.TimerRingsFor, AddedAction.TimerBelowZero, AddedAction.TimerAlert,
            // A "New keyboard shortcut" row has no default to edit: "New" is the whole of what it offers.
            AddedAction.ShortcutNew,
            // User rule 2026-10-18 (*"I don't see the default micro group in the action section of an alarm element"*):
            // an alarm's settings and a reminder's, what a new one starts with ([SchedulerState.newAlarmDefaults]…) —
            // and when it is set ([SchedulerState.newAlarmTimes], the default's "Date and time" / "Time").
            AddedAction.AlarmNew, AddedAction.AlarmTime, AddedAction.AlarmDays, AddedAction.AlarmRingsFor,
            AddedAction.AlarmRepeat, AddedAction.AlarmAlert, AddedAction.AlarmOnOff,
            AddedAction.ReminderNew, AddedAction.ReminderEvery, AddedAction.ReminderTime, AddedAction.ReminderAlert,
            // User rule 2026-11-02 (*"I don't see the actions for the default configurations for the workplace setup
            // element"*): what a new one starts with ([SchedulerState.newWorkplaceDefaults]), no name, as an alarm's.
            AddedAction.WorkplaceNew, AddedAction.WorkplaceOsChoice, AddedAction.WorkplaceWindows,
            // …and a "New timer" row, which showed none of the timers' settings above; and the "New" of the kinds with no
            // default configuration to edit, as a "New keyboard shortcut" row.
            AddedAction.TimerNew, AddedAction.TaskNew, AddedAction.CategoryNew, AddedAction.PeriodNew, AddedAction.ChronoNew,
            AddedAction.MdNew, AddedAction.AudioNew, AddedAction.PlaylistNew,
            // User 2026-12-01: what a new task is named and given.
            AddedAction.TaskNewName, AddedAction.TaskNewCategories,
        )

    /**
     * User 2026-12-01: **the actions of a kind's default configuration alone** — about what a new one starts with, never
     * about an element that exists: in "Default configuration of a new …" and on its creation row, not among an
     * element's own rows ([groupedActions]).
     */
    val DEFAULT_ONLY_ACTIONS: Set<AddedAction> = setOf(AddedAction.TaskNewName, AddedAction.TaskNewCategories)

    /**
     * [sections] as the top right section lists them for [added] (anomaly 2026-10-04: a "New quota" creation row
     * showed Delete and Duplicate): a kind reached ONLY through its creation row — no element of the kind is added —
     * keeps the actions that edit the default configuration ([DEFAULT_CONFIGURATION_ACTIONS]) and nothing else. With
     * an element of the kind added too, the whole section stands: its other actions are that element's.
     */
    fun actionsFor(sections: List<Pair<Kind?, List<AddedAction>>>, added: List<Result>): List<Pair<Kind?, List<AddedAction>>> =
        sections.mapNotNull { (kind, actions) ->
            if (kind == null) {
                // The calendar's actions are those of an element that can be on the calendar (user rule 2026-10-05).
                // A "New task" / "New alarm" row too: "Add to the calendar" lays a new one of its kind (user 2026-12-05).
                val onCalendar = added.any { it.kind in CALENDAR_ADD_KINDS || calendarLaysCreation(it) }
                // A timer's place on the calendar is the moment it ends, which its run states and moves (user rule
                // 2026-10-12): with nothing but timers added there is no block to list.
                val onlyTimers = added.all { it.kind == Kind.Timer }
                // A creation row is no element, and tasks alone have their own category actions.
                // ...nor is a row of the actions section, added to that section's own list (user rule 2026-11-13).
                val elements = added.any { ElementTree.isElement(it.kind) && it.kind != Kind.Action }
                // User 2026-12-16: a "New …" row has the values every element has, its defaults ([ElementDefaults]).
                val newRows = added.any { it.kind == Kind.Creation && ElementDefaults.levelOfKey(keyOf(it)) != null }
                val onlyTasks = added.all { it.kind == Kind.Task }
                // Deep copy: of elements that have a sub-tree to copy; what only a task carries, where a task is added.
                val copied = added.any { deepCopyable(it.kind) }
                val anyTask = added.any { it.kind == Kind.Task }
                actions.filter {
                    (onCalendar || it !in CALENDAR_ACTIONS) && !(onlyTimers && (it == AddedAction.CalendarBlocks || it in BLOCK_EDIT_ACTIONS)) &&
                        (elements || it !in ELEMENT_ACTIONS || (it in ElementDefaults.ACTIONS && newRows)) && !(onlyTasks && (it in ELEMENT_CATEGORY_ACTIONS || it == AddedAction.ElementPriority)) &&
                        (copied || it !in DEEP_COPY_ACTIONS) && (anyTask || it !in DEEP_COPY_TASK_ACTIONS)
                }.takeIf { it.isNotEmpty() }?.let { kind to it }
            } else if (added.any { it.kind == kind } || !defaultConfigurationAdded(added, kind)) {
                // The lowest countdown is of SEVERAL timers, the highest count of several chronos: one alone has its own run.
                val severalTimers = added.count { it.kind == Kind.Timer } > 1
                val severalChronos = added.count { it.kind == Kind.Chrono } > 1
                // The Sleep schedule is the Sleep period's: listed where that period is added.
                val sleepAdded = added.any(::isSleepPeriod)
                val eyeBreakAdded = added.any(::isEyeBreak)
                // A tree's actions are those of every task belonging to a tree (user rule 2026-11-13).
                val treeRootAdded = added.any(::belongsToTree)
                (
                    kind to actions.filter {
                        (severalTimers || it != AddedAction.TimerLowestCountdown) &&
                            (severalChronos || it != AddedAction.ChronoHighestCount) &&
                            (sleepAdded || it != AddedAction.PeriodSleepSchedule) &&
                            (eyeBreakAdded || it != AddedAction.PeriodGuidesBlinks && it != AddedAction.PeriodEyeGoals) &&
                            (treeRootAdded || it != AddedAction.TaskTreeName) &&
                            // A node of the tree changes nothing itself: no state to show.
                            (it != AddedAction.ConfigurationStates || added.any { row -> settingOf(row) != null }) &&
                            (it != AddedAction.ConfigurationContextStates || added.any { row -> settingOf(row) != null }) &&
                            // A menu control's action is its setting's alone: listed where that setting is added.
                            APP_SETTING_CONTROL_ACTIONS[it]?.let { setting -> appSettingAdded(added, setting) } != false
                    }
                )
                    .takeIf { it.second.isNotEmpty() }
            } else {
                actions.filter { it in DEFAULT_CONFIGURATION_ACTIONS }.takeIf { it.isNotEmpty() }?.let { kind to it }
            }
        }

    /** The added elements' parents and categories: nothing a list without an element offers ([actionsFor]). */
    val ELEMENT_CATEGORY_ACTIONS: Set<AddedAction> = setOf(AddedAction.ElementAddCategory, AddedAction.ElementRemoveCategory)
    val ELEMENT_ACTIONS: Set<AddedAction> = ELEMENT_CATEGORY_ACTIONS + setOf(AddedAction.ElementParents, AddedAction.ElementMd, AddedAction.ElementDisplayMode, AddedAction.ElementAssociations, AddedAction.ElementAssociatedIn, AddedAction.ElementTitledLists, AddedAction.ElementAllCategories, AddedAction.ElementSubList, AddedAction.ElementQuickAdd, AddedAction.ElementNever, AddedAction.ElementInCategory, AddedAction.ElementPriority, AddedAction.ElementTimers, AddedAction.ElementCallers)

    /**
     * User rule 2026-11-12: **the Search window "Add a parent" opens**, *"with the search configuration of only tasks"*: the
     * tasks, by title, as a cell's Edit Mode lists them ([PICKER_SORTS]); a click picks the parent.
     */
    val ADD_PARENT_SEARCH: Config by lazy { contextDefault(ADD_PARENT_CONTEXT) }

    /**
     * The children of "Parents" ([AddedAction.ElementParents]), in their order. User rule 2026-11-12: each is a field, the
     * child of "Parents" directly, named by its grey text ([placeholder]) — no row of its own around it.
     */
    enum class ParentsChild(val placeholder: String) { List("list of parents"), Add("add a parent") }

    /**
     * User rule 2026-11-12: **the Search window of the "List of parents"** of [children]: every element kind a parent can
     * be (a category has its own actions: not here), only the parents of [children] ([Filters.parentsOf]), each with its
     * drop button ([Config.dropButtons]). [current] is what the user made of it since (its bar, its other settings): the
     * question it asks is set again, the rest kept.
     */
    /**
     * Anomaly 2026-11-15 (*"when I opened 'list of parents', then selected 'show the added elements', an element was there
     * even though I didn't click on the element in the search result list"*): **the "List of parents" of [children] as it
     * is shown** — [parentsListConfig], its added elements those that are parents of [children] still. Its configuration
     * is kept by the row it is opened from, and a group's row ("every element", a kind's) is the same for every set of
     * elements: what was added to the list of others' parents was in this one's.
     */
    fun parentsListShown(state: SchedulerState, children: List<String>, current: Config?): Config {
        val shown = parentsListConfig(children, current)
        if (shown.added.isEmpty()) return shown
        val distance = shown.filters.parentDistance.takeIf { it != PARENT_DISTANCE_HIGHEST }
        val parents = ElementTree.parentsWithin(ElementTree.parentIndex(state), children, distance)
        return shown.copy(added = shown.added.filter { it in parents })
    }

    fun parentsListConfig(children: List<String>, current: Config? = null): Config {
        // The question it asks is set again: the context's types, those children.
        val default = contextDefault(PARENTS_LIST_CONTEXT)
        val base = current ?: default
        return base.copy(
            kinds = default.kinds,
            pageTypesOnly = default.pageTypesOnly,
            filters = base.filters.copy(parentsOf = children.toSet()),
        )
    }

    /**
     * **One group of the actions section** (user rule 2026-10-10): the added elements its actions act on ([members])
     * and those actions, in the order they are listed. [kind] is the kind the group is about, null for the group of
     * every element; [element] says the group is ONE element's own.
     */
    data class ActionGroup(
        val kind: Kind?,
        val members: List<Result>,
        val actions: List<AddedAction>,
        val element: Boolean = false,
        /**
         * What the group holds besides its own actions, under a heading of its own inside it: the DEFAULT
         * CONFIGURATION of the kind — what a new element starts with — in the group of several elements of a kind
         * that has one (user rule 2026-10-10). Its members are the kind's creation row, which is what those editors
         * read the default through.
         */
        val inner: List<ActionGroup> = emptyList(),
        /** The heading of an [inner] group, which is not named after its members. */
        val heading: String? = null,
        /** What ONE element contains, which [actionGroups] puts first while the section's bar is found in it. */
        val contents: Boolean = false,
        /**
         * User rule 2026-11-25: an [inner] group of actions that is no default configuration — the "Deep copy" group
         * ([DEEP_COPY_GROUP]) — known by this tag and its members.
         */
        val tag: String? = null,
        /**
         * User 2026-12-16 (*"If timer A and B suddenly share the same minute count but not timer C, and there was no group
         * involving only timer A and B, then this group is created"*): what the elements of a group made because they share
         * values hold ([valueGroups]) — each value's name and what it is; empty for every other group.
         */
        val shares: List<String> = emptyList(),
    ) {
        /**
         * What the group is known by across edits of the list — what its expansion arrow is remembered under
         * ([Config.collapsedActionGroups]): the element of an element's group, the kind of a kind's (however many of
         * it are added), one name for the group of every element.
         */
        val id: String
            get() = when {
                contents -> "contents/" + members.joinToString(",") { keyOf(it) }
                tag != null -> tag + "/" + members.joinToString(",") { keyOf(it) }
                heading != null -> "default/" + kind?.name
                element -> "element/" + members.joinToString(",") { keyOf(it) }
                kind != null -> "kind/" + kind.name
                else -> "all"
            }

        /** The heading the section writes over the group. */
        val title: String
            get() {
                val label = kind?.label?.replaceFirstChar { it.uppercase() }
                return when {
                    heading != null -> heading
                    element || contents -> listOfNotNull(label, members.singleOrNull()?.name?.takeIf { it.isNotBlank() }).joinToString(": ")
                    shares.isNotEmpty() -> (label ?: "Every element") + ": " + members.joinToString(", ") { it.name } + "  ·  the same " + shares.joinToString(", ")
                    else -> (label ?: "Every element") + "  ·  " + members.size
                }
            }
    }

    /**
     * An element's own actions that stay ITS OWN where several elements are added: what is drawn one block per element
     * (where a quota stands, a timer's run, a history unit's facts, a task's paths) or names one element (a category's
     * name is unique; "Start now" starts one task). Every other own action is ONE field over the elements it is given,
     * so the group of several elements of a kind lists it too — to write to all of them at once.
     */
    val PER_ELEMENT_ACTIONS: Set<AddedAction> =
        setOf(
            // User 2026-12-16: not a timer's run — a group of several has ONE countdown over them ([TimerCountdownMinutes]).
            AddedAction.QuotaProgress, AddedAction.QuotaLookTimes, AddedAction.QuotaLoops,
            AddedAction.ChronoRun, AddedAction.HistoryRules, AddedAction.HistoryInformation, AddedAction.TaskPaths, AddedAction.TaskChildren,
            AddedAction.TaskCellCategories, AddedAction.TaskFulfilment, AddedAction.TaskFulfilledBy,
            AddedAction.TaskStartNow, AddedAction.TaskEdit, AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar,
            AddedAction.CategoryName, AddedAction.ShortcutChord, AddedAction.ShortcutWindow,
            AddedAction.PeriodSleepSchedule,
        ) + CLAUDE_ENTRY_ACTIONS

    /** Whether [result] is a task belonging to a tree ([TaskResult.treeRoots]): it has the tree's actions. */
    fun belongsToTree(result: Result): Boolean = (result as? TaskResult)?.treeRoots?.isNotEmpty() == true

    /** The roots of the trees [rows] belong to, each once, in order: what their "Tree name" names. */
    fun treeRootsOf(rows: List<Result>): List<TaskId> = rows.flatMap { (it as? TaskResult)?.treeRoots.orEmpty() }.distinct()

    /**
     * User rule 2026-11-13: **the trees every task of the live tree belongs to** — each task standing directly under the
     * global root is a tree's root, and the tree is what stands under it, at any depth (a mirrored task in several).
     * One walk down from each root, each sub-list once per tree; a task in no tree has none.
     */
    fun treeRootsByTask(state: SchedulerState): Map<TaskId, Set<TaskId>> {
        val out = HashMap<TaskId, MutableSet<TaskId>>()
        fun titled(id: TaskId?) = id?.takeIf { state.tasks[it]?.title?.isNotEmpty() == true }
        val tops = state.lists[state.rootListId]?.cellIds.orEmpty().mapNotNull { titled(state.cells[it]?.taskId) }.distinct()
        for (top in tops) {
            val seenLists = HashSet<CellListId>()
            val pending = ArrayDeque(listOf(top))
            while (pending.isNotEmpty()) {
                val task = pending.removeLast()
                if (!out.getOrPut(task, ::LinkedHashSet).add(top)) continue
                val list = state.tasks[task]?.childListId ?: continue
                if (!seenLists.add(list)) continue
                state.lists[list]?.cellIds?.forEach { cell -> titled(state.cells[cell]?.taskId)?.let(pending::add) }
            }
        }
        return out
    }

    /** Whether [result] is the Sleep period — the one element the Sleep schedule's fields are an action of. */
    fun isSleepPeriod(result: Result): Boolean =
        result is ItemResult && result.kind == Kind.RestrictivePeriod && result.id == PeriodKinds.SLEEP

    /** Whether [result] is an eye break announced where it starts: what the guided blinks are an action of ([BlinkSet]). */
    fun isEyeBreak(result: Result): Boolean =
        result is ItemResult && result.kind == Kind.RestrictivePeriod && (result.id == PeriodKinds.BREAK_5MIN || result.id == PeriodKinds.BREAK_15MIN)

    /**
     * The actions about a SET of elements as such — a command every member takes alike (make one, copy them, delete
     * them, take them off the list) — as opposed to an element's OWN configuration (its title, where it stands, its
     * settings), which differs from one element to the next. The general actions and an app setting's are all of the
     * first sort ([isSetAction]).
     */
    val SET_ACTIONS: Set<AddedAction> by lazy {
        AddedAction.entries.filterTo(HashSet()) { it.label == "New" || it.label == "Duplicate" || it.label == "Delete" } +
            setOf(
                AddedAction.CreationSearchAll, AddedAction.TaskAddCategory, AddedAction.TaskRemoveCategory,
                AddedAction.TaskAddCategoryUnder, AddedAction.TaskRemoveCategoryUnder,
                AddedAction.TaskCopyIds, AddedAction.TaskCollapseSubtrees,
                AddedAction.TaskAddDefaultSubtree, AddedAction.AlarmTimeNow, AddedAction.ReminderTimeNow,
                AddedAction.PeriodReset, AddedAction.TimerLowestCountdown, AddedAction.ChronoHighestCount,
                AddedAction.NotificationCalendar, AddedAction.TaskRelationKeep, AddedAction.TaskRelationDrop,
            ) + DEEP_COPY_ACTIONS
    }

    /**
     * User rule 2026-11-25: **the rows of the "Deep copy" group** ([DEEP_COPY_GROUP]), in their order: what the deep copy
     * window asked, each a row of its own, then the copy itself. About the account's settings and the added tasks as a set.
     */
    val DEEP_COPY_ACTIONS: List<AddedAction> =
        listOf(
            AddedAction.DeepCopyMaxDepth, AddedAction.DeepCopyWholeSubtree, AddedAction.DeepCopyIds, AddedAction.DeepCopyTitles,
            AddedAction.DeepCopyWeightTables,
            AddedAction.DeepCopyPercentages, AddedAction.DeepCopyMinimumTime, AddedAction.DeepCopyText, AddedAction.DeepCopyExcludeTitle,
            AddedAction.DeepCopyPath, AddedAction.TaskDeepCopy, AddedAction.DeepCopyReset,
        )

    /**
     * User 2026-11-26: a menu's "Entries, in order" an older build wrote — "collapse sub-trees" is "collapse", "retract with
     * every sub-child" is gone. Healed on load, so a saved order keeps the entry.
     */
    fun healedEntries(entries: List<String>): List<String> =
        entries.mapNotNull { id ->
            when (id) {
                "collapse sub-trees" -> "collapse"
                // User rule 2026-12-01: Delete takes the row out of its list; "delete" is wiping out, in the task's actions.
                "delete (del)" -> "remove from this list (del)"
                "retract with every sub-child" -> null
                else -> id
            }
        }.distinct()

    /** The rows of the "Deep copy" group about what a task alone carries: listed where a task is added. */
    val DEEP_COPY_TASK_ACTIONS: Set<AddedAction> =
        setOf(AddedAction.DeepCopyWeightTables, AddedAction.DeepCopyPercentages, AddedAction.DeepCopyMinimumTime, AddedAction.DeepCopyText)

    /**
     * Whether an element of [kind] has a deep copy (user 2026-11-26: not only a task): every element of the account — not
     * a creation row, an option, a row of an actions section, the calendar or a window, which hold no sub-tree.
     */
    fun deepCopyable(kind: Kind): Boolean =
        ElementTree.isElement(kind) && kind !in setOf(Kind.Option, Kind.Action, Kind.Calendar, Kind.Window)

    /**
     * User 2026-11-26: **the deep copy of elements that are no task** ([keys]) — each a line, its children ([ElementTree.childrenOf])
     * a tab further in, down to [maxDepth] levels (the element itself the first); its id an attribute line under it where
     * [includeIds]; an element titled [excludeTitle] left out with its sub-tree. Each element once along a branch (a loop
     * two devices made is cut). A task copies with its cells ([SchedulerDomain.copyCellsText]).
     */
    fun elementsCopyText(
        state: SchedulerState,
        keys: List<String>,
        maxDepth: Int,
        includeIds: Boolean,
        excludeTitle: String,
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        includeTitles: Boolean = true,
        /**
         * What else the app shows of an element, said by the surface that shows it (a history unit's facts, which its
         * "Information" lists — the History window's own list, drawn in the UI): more "label: value" lines.
         */
        moreLines: (Result) -> List<Pair<String, String>> = { emptyList() },
    ): String {
        if (maxDepth < 1) return ""
        val rows = HashMap<String, Result?>()
        fun rowOf(key: String): Result? =
            rows.getOrPut(key) { resolve(state, listOf(key), { emptyMap() }, claudeLogs = claudeLogs).firstOrNull() }
        fun nameOf(key: String): String = rowOf(key)?.name ?: key.substringAfter('/')
        val sb = StringBuilder()
        fun walk(key: String, depth: Int, path: Set<String>) {
            val name = nameOf(key)
            if (excludeTitle.isNotEmpty() && name == excludeTitle) return
            repeat(depth) { sb.append(TAB) }
            // User 2026-11-27 ([SchedulerDomain.CopyOptions.includeTitles]): titles off, the element is its id alone.
            sb.append(if (includeTitles) name else copiedId(key)).append(NEWLINE)
            if (includeIds && includeTitles) {
                repeat(depth + 1) { sb.append(TAB) }
                sb.append("- id: ").append(copiedId(key)).append(NEWLINE)
            }
            // User rule 2026-11-27 (*"I want the app to easily get the user any info they want"*): the element's state, each
            // action of its kind holding a value a line ([elementStateLines]) — a copy naming an alarm says when it rings.
            if (includeTitles) rowOf(key)?.let { row ->
                for ((label, value) in factsOf(state, row) + moreLines(row)) {
                    repeat(depth + 1) { sb.append(TAB) }
                    sb.append("- ").append(label).append(": ")
                        .append(value.replace("\n", "\n" + TAB.toString().repeat(depth + 2))).append(NEWLINE)
                }
            }
            if (depth + 1 >= maxDepth) return
            for (child in ElementTree.childrenOf(state, key, claudeLogs)) if (child !in path) walk(child, depth + 1, path + child)
        }
        for (key in keys) walk(key, 0, setOf(key))
        return sb.toString()
    }

    /**
     * User rule 2026-11-27: **the state of [row] as "label: value" lines** — each action of its kind ([AddedAction.section])
     * and its md elements, as [actionValueText] says them; none that only repeats its name. What a deep copy writes under
     * an element, so the text handed to Claude Code says what the app shows of it.
     */
    /**
     * User rule 2026-11-27 (*"can you guarantee that any random request I will give you the user will be able to get the
     * result list?"*): **every fact the app has of [row], as "label: value" lines** — the one list both its deep copy
     * ([elementsCopyText]) and the bars' "Where to search › Facts" ([SearchField.Facts]) read, so what can be copied of a
     * row can be searched, and the bars' formula (AND, OR, NOT) and regular expressions combine any of it. Its state
     * ([elementStateLines]); a history unit's own: when, on which device, what it changed and which search configuration
     * where ([historyUnitFacts]).
     */
    fun factsOf(
        state: SchedulerState,
        row: Result,
        nowMillis: Long = org.example.project.time.SystemAppClock.nowMillis(),
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        /** How deep in a context's own result list this row is read ([contextRowFacts]): its rows say none of theirs. */
        depth: Int = 0,
    ): List<Pair<String, String>> =
        elementStateLines(state, row, nowMillis) +
            // User 2026-12-09: when it was created ([createdAt]), as every time of a fact is said ([factTime]).
            (if (row.kind == Kind.HistoryUnit || row.kind == Kind.Notification || row.kind in CLAUDE_KINDS) emptyList()
            else createdAt(state, keyOf(row))?.let { listOf("Created" to factTime(it, timeZone)) }.orEmpty()) +
            (if (row.kind == Kind.HistoryUnit) (row as? ItemResult)?.id?.let { historyUnitOf(state, it) }?.let { historyUnitFacts(state, it, timeZone) }.orEmpty() else emptyList()) +
            checkFacts(state, keyOf(row), timeZone) +
            (if (row.kind == Kind.Context && depth == 0) contextRowFacts(state, (row as ItemResult).id, nowMillis, timeZone) else emptyList())

    /**
     * User request 2026-11-27 (*"every context where search configurations show a result list where the 3rd row has a
     * title that starts with the letter d"*): **the first [CONTEXT_FACT_ROWS] rows the context's configuration lists**, as
     * "Row 1: <name>"... - the account's default of it ([ContextDomain.configOf]) run through the one [results], over the
     * account's rows (a list whose rows its caller gives - a menu, a drop-down - is searched here as a window of the
     * account would be: the caller is not known).
     */
    private fun contextRowFacts(state: SchedulerState, id: String, nowMillis: Long, timeZone: TimeZone): List<Pair<String, String>> =
        contextRows(state, id, nowMillis, timeZone).take(CONTEXT_FACT_ROWS).mapIndexed { i, row -> "Row ${i + 1}" to row.name }

    /**
     * **The rows the context [id]'s list would show if it were opened now** - the account's default of it
     * ([ContextDomain.configOf], its categories laid in) run through the one [results] over the account's rows: what a
     * context's facts ("Row 3: …") and "Rows it lists" both read (user 2026-12-01). A list whose rows its caller gives
     * (a menu, a drop-down) is searched as a window of the account would be: the caller is not known.
     */
    fun contextRows(state: SchedulerState, id: String, nowMillis: Long, timeZone: TimeZone): List<Result> {
        val config = ContextDomain.configOf(state, id)
        return results(
            state, config.searchedKinds, config.query, filters = config.filters, sorts = config.sorts, timeZone = timeZone,
            nowMillis = nowMillis, match = config.filters.queryOptions, extraQueries = config.extraQueries,
            queryFormula = config.queryFormula, factsDepth = 1,
        )
    }

    /** "Rows it lists" counts the context's own list ([Filters.rowsListedOf]). */
    const val ROWS_LISTED_ITSELF: String = "itself"

    /** "Rows it lists" counts the list a ▾ context opens from ([ContextDomain.openerOf]). */
    const val ROWS_LISTED_OPENER: String = "opener"

    val ROWS_LISTED_OPTIONS: List<String> = listOf(ROWS_LISTED_ITSELF, ROWS_LISTED_OPENER)

    /** How a [Filters.rowsListedOf] reads in its drop-down. */
    fun rowsListedOfLabel(of: String): String = if (of == ROWS_LISTED_OPENER) "in the list it opens from" else "in its own list"

    /** User 2026-12-01: a text at the left of the row at place [row] (1 = first) of a list ([Config.rowText]). */
    data class RowText(val row: Int, val text: String)

    /** How many of a context's rows its facts say ([contextRowFacts]). */
    const val CONTEXT_FACT_ROWS: Int = 10

    /** "Letters at places" reads a row's name ([Filters.lettersIn]). */
    const val LETTERS_IN_NAME: String = "name"

    /** "Letters at places" reads a row's id. */
    const val LETTERS_IN_ID: String = "id"

    /** What "Letters at places" can read, in its drop-down's order: the name, the id, a context's list row N ("row 3"). */
    val LETTERS_IN_OPTIONS: List<String> = listOf(LETTERS_IN_NAME, LETTERS_IN_ID) + (1..CONTEXT_FACT_ROWS).map { "row $it" }

    /** How many numbered boxes "Letters at places" has. */
    const val LETTER_PLACES: Int = 8

    /** How a [Filters.lettersIn] reads in the drop-down: "its name", "its id", "row 3 of its list". */
    fun lettersInLabel(lettersIn: String): String = when (lettersIn) {
        LETTERS_IN_NAME -> "its name"
        LETTERS_IN_ID -> "its id"
        else -> "$lettersIn of its list"
    }

    /** "1st", "2nd", "3rd", "5th". */
    fun ordinal(n: Int): String = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    /**
     * The text "Letters at places" reads of [row]: its name, its id, or - a context's - the name of row N of the list its
     * configuration shows, read through the one [contextRowFacts]; null where the row has none (another type's "row 3").
     */
    fun lettersTextOf(state: SchedulerState, row: Result, lettersIn: String, nowMillis: Long, timeZone: TimeZone): String? = when (lettersIn) {
        LETTERS_IN_NAME -> row.name
        LETTERS_IN_ID -> (row as? ItemResult)?.id
        else -> {
            val n = lettersIn.removePrefix("row ").toIntOrNull()
            if (n == null || row.kind != Kind.Context) null
            else contextRowFacts(state, (row as ItemResult).id, nowMillis, timeZone).getOrNull(n - 1)?.second
        }
    }

    /** [text] has each of [letters] at its place (1 = first), any capitals; no text answers nothing. */
    fun lettersAnswer(letters: Map<Int, Char>, text: String?): Boolean =
        text != null && letters.all { (at, letter) -> text.getOrNull(at - 1)?.equals(letter, ignoreCase = true) == true }

    /**
     * User request 2026-11-27 (*"all the rows with a check box the user checked on a Sunday"*): **when each row was checked
     * or unchecked, and where** - "Checked: on · 2026-11-22 10:00 sunday · Search#2 › Types" - read off every history unit
     * ([org.example.project.scheduler.state.ConfigurationChange.checks]): an option of a check-box configuration by its row
     * ([checkedRowKey]), an element checked in a list of elements by its own. Built once per histories value.
     */
    fun checkFacts(state: SchedulerState, key: String, timeZone: TimeZone): List<Pair<String, String>> =
        checksOf(state, key).map { "Checked" to "${if (it.on) "on" else "off"} · ${factTime(it.timeMillis, timeZone)} · ${it.path}" }

    /** One check of a row ([checksOf]): when, whether it was checked (true) or unchecked, and where it was. */
    data class Check(val timeMillis: Long, val on: Boolean, val path: String) {
        fun dayOfWeek(timeZone: TimeZone): DayOfWeek = Instant.fromEpochMilliseconds(timeMillis).toLocalDateTime(timeZone).dayOfWeek
    }

    /**
     * User requests 2026-11-27 and 2026-11-28: **every check and uncheck of the row [key]**, the one index both its facts
     * ([checkFacts]) and "Checked on" ([Filters.checkedOnDays]) read, built once per histories value off every unit's
     * [org.example.project.scheduler.state.ConfigurationChange.checks].
     */
    fun checksOf(state: SchedulerState, key: String): List<Check> {
        val cached = checkIndex
        val index =
            if (cached != null && cached.first === state.histories) cached.second
            else HashMap<String, MutableList<Check>>().also { out ->
                for (category in HistoryCategory.entries) for (unit in state.histories.forCategory(category).units) {
                    for (change in unit.delta.configurationChanges) for ((item, on) in change.checks) {
                        out.getOrPut(checkedRowKey(change.setting, item), ::ArrayList) += Check(unit.timeMillis, on, change.path)
                    }
                }
            }.also { checkIndex = state.histories to it }
        return index[key].orEmpty()
    }

    /**
     * User request 2026-11-28: **when the element [key] was changed** - the time of every history unit whose
     * [org.example.project.scheduler.state.changedElements] names it, the one index "Changed from" / "Changed until" read
     * (the reverse of "Changed element"). Built once per histories value.
     */
    /**
     * User request 2026-11-29 (walked: *"sorted by the time the user gave them this category"*): **when the element [key]
     * was given the categories it carries now** ([carried], its parents - [ElementTree.parentIndex]) - the latest time a
     * history unit not undone gave it one of them ([org.example.project.scheduler.state.categoriesGiven]). Null: none was
     * given since the history began. Built once per histories value.
     */
    fun categoryGivenAt(state: SchedulerState, key: String, carried: Set<String>): Long? {
        val cached = categoryGivenIndex
        val index =
            if (cached != null && cached.first === state.histories) cached.second
            else HashMap<String, HashMap<String, Long>>().also { out ->
                for (category in HistoryCategory.entries) for (unit in state.histories.forCategory(category).units) {
                    if (unit.undone) continue
                    for ((child, parent) in unit.delta.categoriesGiven) {
                        val times = out.getOrPut(child, ::HashMap)
                        if ((times[parent] ?: Long.MIN_VALUE) < unit.timeMillis) times[parent] = unit.timeMillis
                    }
                }
            }.also { categoryGivenIndex = state.histories to it }
        // The time kept with the category first ([CategoryTime]): the history forgets, it does not.
        val storedCache = categoryTimeIndex
        val stored =
            if (storedCache != null && storedCache.first === state.categoryTimes) storedCache.second
            else state.categoryTimes.associate { it.id to it.atMillis }.also { categoryTimeIndex = state.categoryTimes to it }
        val times = index[key].orEmpty()
        return carried.mapNotNull { category -> stored[ElementTree.linkId(category, key)] ?: times[category] }.maxOrNull()
    }

    /**
     * What the sort "when given its category" ([SortKey.CategoryGiven]) reads of a row carrying [carried]: [categoryGivenAt],
     * else - a category carried and dated nowhere, given before the history began and before its time was kept -
     * [GIVEN_BEFORE_ANY_TIME], earlier than every known time, so it comes FIRST in ascending order, as it was. Null: no
     * category carried.
     */
    fun categoryGivenOrder(state: SchedulerState, key: String, carried: Set<String>): Long? {
        val categories = carried.filterTo(HashSet()) { ElementTree.kindOf(it) == Kind.Category }
        if (categories.isEmpty()) return null
        return categoryGivenAt(state, key, categories) ?: GIVEN_BEFORE_ANY_TIME
    }

    /** A category given before anything dates it ([categoryGivenOrder]). */
    const val GIVEN_BEFORE_ANY_TIME: Long = Long.MIN_VALUE

    /** How a row's [categoryGivenOrder] reads on it ("Row layout"'s part): a date, or "before <the oldest unit's date>". */
    fun categoryGivenLabel(state: SchedulerState, at: Long?, timeZone: TimeZone = TimeZone.currentSystemDefault()): String? {
        at ?: return null
        fun day(millis: Long) = Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZone).let {
            "${it.date} ${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}"
        }
        if (at != GIVEN_BEFORE_ANY_TIME) return "category given " + day(at)
        val oldest = HistoryCategory.entries.mapNotNull { state.histories.forCategory(it).units.minOfOrNull { u -> u.timeMillis } }.minOrNull()
        return if (oldest == null) "category given before this device's history" else "category given before " + day(oldest)
    }

    @Volatile
    private var categoryTimeIndex: Pair<List<CategoryTime>, Map<String, Long>>? = null

    @Volatile
    private var categoryGivenIndex: Pair<org.example.project.scheduler.state.SchedulerHistories, Map<String, Map<String, Long>>>? = null

    fun changeTimesOf(state: SchedulerState, key: String): List<Long> {
        val cached = changeIndex
        val index =
            if (cached != null && cached.first === state.histories) cached.second
            else HashMap<String, MutableList<Long>>().also { out ->
                for (category in HistoryCategory.entries) for (unit in state.histories.forCategory(category).units) {
                    for (element in unit.delta.changedElements) out.getOrPut(element.key, ::ArrayList) += unit.timeMillis
                }
            }.also { changeIndex = state.histories to it }
        return index[key].orEmpty()
    }

    @Volatile
    private var changeIndex: Pair<org.example.project.scheduler.state.SchedulerHistories, Map<String, List<Long>>>? = null

    @Volatile
    private var checkIndex: Pair<org.example.project.scheduler.state.SchedulerHistories, Map<String, List<Check>>>? = null

    /**
     * User request 2026-11-27: **the check-box configurations and the items each one checks**, in their drop-down's order -
     * the one list their drop-downs offer (`SettingEditor`) and the rows the account lists of them ([checkBoxOptionRows]). An item
     * that is an element (a key) is no option: it is that element's row.
     */
    val CHECK_BOX_OPTIONS: Map<Setting, List<Enum<*>>> by lazy {
        linkedMapOf(
            Setting.Types to Kind.entries,
            Setting.NoParentOfKinds to NO_PARENT_OF_KIND_OPTIONS,
            Setting.HistoryChangedKindsSetting to HISTORY_CHANGED_KINDS,
            Setting.HistoryWindowChangeSetting to WindowChange.entries,
            Setting.NotificationSourceSetting to org.example.project.scheduler.state.NotificationSource.entries,
            Setting.WindowListedKindsSetting to WINDOW_LISTED_KIND_OPTIONS,
        )
    }

    /** What "No parent of the types" checks. */
    val NO_PARENT_OF_KIND_OPTIONS: List<Kind> by lazy { Kind.entries.filter(ElementTree::isElement) }

    /** What "Lists types" checks. */
    val WINDOW_LISTED_KIND_OPTIONS: List<Kind> by lazy { Kind.entries.filter { it != Kind.Creation } }

    /**
     * User request 2026-11-27: **each check box of a check-box configuration is a search configuration element of its own**
     * - "Types › alarm", on or off - so the rows with a check box can be listed, and what was checked found
     * ([checkFacts]). Id "<its configuration>.<the item>", named by the item, its configuration's path as detail.
     */
    fun checkBoxOptionRows(): List<ItemResult> =
        CHECK_BOX_OPTIONS.flatMap { (setting, items) ->
            val path = (homePathOf(setting) + setting.label).joinToString(" › ")
            items.map { item -> ItemResult(Kind.SearchConfiguration, checkBoxRowId(setting, item), checkBoxOptionLabel(item), path) }
        }

    private fun checkBoxRowId(setting: Setting, item: Enum<*>): String = setting.name + "." + item.name

    /** The name of an item of [CHECK_BOX_OPTIONS]. */
    fun checkBoxOptionLabel(item: Any): String =
        when (item) {
            is Kind -> item.label
            is org.example.project.scheduler.state.NotificationSource -> item.label
            is WindowChange -> item.label
            is Enum<*> -> item.name
            else -> item.toString()
        }

    /** The row [item] checked in [setting] is: an element by its key, else the option row of the configuration. */
    fun checkedRowKey(setting: Setting, item: Any): String =
        (item as? String)?.takeIf { ElementTree.kindOf(it) != null }
            ?: (Kind.SearchConfiguration.name + "/" + ((item as? Enum<*>)?.let { checkBoxRowId(setting, it) } ?: (setting.name + "." + item)))

    /** "2026-10-04 13:20 sunday": an instant as the facts say it, its weekday spelled so a bar finds it. */
    fun factTime(millis: Long, timeZone: TimeZone): String =
        dateTime(millis, timeZone) + " " + Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZone).dayOfWeek.name.lowercase()

    /**
     * What the app knows of a device by its id, beside its id — "phone", "desktop" — read off its sessions by `App`
     * ([org.example.project.scheduler.persistence.ActiveSessionRecord.kind]); empty where none is known. A history unit's
     * "Device" fact says it, so a unit made on the phone is found by "Device: phone".
     */
    @Volatile
    var deviceKinds: () -> Map<String, String> = { emptyMap() }

    /** A history unit's facts the state holds ([factsOf]): its time, its device, what it changed and which configuration where. */
    fun historyUnitFacts(state: SchedulerState, unit: HistoryUnit, timeZone: TimeZone): List<Pair<String, String>> {
        val time = factTime(unit.timeMillis, timeZone)
        val me = org.example.project.scheduler.state.SchedulerReducer.deviceId()
        val device = listOfNotNull(
            unit.deviceId.ifEmpty { "(not recorded)" },
            deviceKinds()[unit.deviceId]?.takeIf { it.isNotBlank() },
            "this device".takeIf { unit.deviceId.isNotEmpty() && unit.deviceId == me },
        ).joinToString(", ")
        val changed = unit.delta.changedElements
        return buildList {
            add("Time" to time)
            add("Device" to device)
            if (changed.isNotEmpty()) {
                val keys = changed.map { it.key }
                val names = resolve(state, keys, { emptyMap() }).associate { keyOf(it) to it.name }
                add("Changed elements" to keys.joinToString(", ") { k -> names[k]?.let { "$it ($k)" } ?: k })
            }
            val changes = unit.delta.configurationChanges
            for (change in changes) add("Changed configuration" to change.path)
            for (change in changes) for ((item, on) in change.checks) {
                add("Checked" to "${if (on) "on" else "off"} · ${change.path} › ${checkBoxOptionLabel(item)}")
            }
        }
    }

    fun elementStateLines(state: SchedulerState, row: Result, nowMillis: Long = org.example.project.time.SystemAppClock.nowMillis()): List<Pair<String, String>> =
        (AddedAction.entries.filter { it.section == row.kind && it != AddedAction.ActionContexts } + AddedAction.ElementMd)
            .mapNotNull { action -> actionValueText(state, action, row, nowMillis)?.takeIf { it != row.name }?.let { action.label to it } }

    private const val TAB: Char = '\t'
    private const val NEWLINE: Char = '\n'

    /** What "Copied down to" shows of elements that are no task: one path to the deepest level [maxDepth] reaches. */
    fun elementsDeepestPath(state: SchedulerState, keys: List<String>, maxDepth: Int, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): List<String> {
        if (maxDepth < 1) return emptyList()
        // Each element measured once ([memo], by the levels still left), a loop cut where it comes back ([walking]).
        val memo = HashMap<Pair<String, Int>, List<String>>()
        val walking = HashSet<String>()
        fun deepest(key: String, left: Int): List<String> {
            if (left <= 1) return listOf(key)
            memo[key to left]?.let { return it }
            walking += key
            val below = ElementTree.childrenOf(state, key, claudeLogs).filter { it !in walking }
                .map { deepest(it, left - 1) }.maxByOrNull { it.size }.orEmpty()
            walking -= key
            return (listOf(key) + below).also { memo[key to left] = it }
        }
        val best = keys.map { deepest(it, maxDepth.coerceAtMost(256)) }.maxByOrNull { it.size }.orEmpty()
        val names = resolve(state, best, { emptyMap() }, claudeLogs = claudeLogs).associate { keyOf(it) to it.name }
        return best.map { names[it] ?: it.substringAfter('/') }
    }

    /**
     * What an [ActionCategory] names in its groups to hold the kind's "Default configuration of a new …" group
     * ([isDefaultsGroup]): a task's "Copy, create & delete" (user 2026-12-01).
     */
    const val DEFAULTS_GROUP: String = "defaults"

    /** Whether [group] is a kind's "Default configuration of a new …" inside a group of its elements: its creation row's. */
    private fun isDefaultsGroup(group: ActionGroup): Boolean =
        group.heading != null && group.members.isNotEmpty() && group.members.all { it.kind == Kind.Creation }

    /** The tag of the group of [DEEP_COPY_ACTIONS] inside a group of elements ([ActionGroup.tag]), and its title. */
    const val DEEP_COPY_GROUP: String = "deepcopy"
    const val DEEP_COPY_TITLE: String = "Deep copy"

    /**
     * [group] with its [DEEP_COPY_ACTIONS] taken into a group of their own inside it (user rule 2026-11-25), and so for the
     * groups inside it. A group without them is as it was.
     */
    private fun withDeepCopyGroup(group: ActionGroup): ActionGroup {
        var inner = group.inner.map(::withDeepCopyGroup)
        var actions = group.actions
        val made = ArrayList<ActionGroup>()
        for ((tag, title, bundle) in TAGGED_GROUPS) {
            val taken = bundle.filter { it in actions }
            if (taken.isEmpty()) continue
            made += ActionGroup(group.kind, group.members, taken, heading = title, tag = tag)
            actions = actions.filterNot { it in taken }
        }
        // User 2026-11-28: an element's actions as a tree of what a new user is after — its own group, a kind's of several.
        val categories = ArrayList<ActionGroup>()
        // Not a creation row's: what a new one starts with is a few rows, read as the default configuration's inner group is.
        val creation = group.members.isNotEmpty() && group.members.all { it.kind == Kind.Creation }
        if (group.kind != null && group.heading == null && group.tag == null && !group.contents && !creation) {
            for (category in actionCategoriesOf(group.kind)) {
                val taken = category.actions.filter { it in actions }
                // ...and the default configuration where the category names it (a task's "Copy, create & delete", user 2026-12-01).
                val held = if (DEFAULTS_GROUP in category.groups) inner.filter(::isDefaultsGroup) else emptyList()
                val within = category.inner.mapNotNull { sub ->
                    sub.actions.filter { it in actions }.takeIf { it.size > 1 }?.let { ActionGroup(group.kind, group.members, it, heading = sub.title, tag = sub.tag) }
                }
                val groups = within + made.filter { it.tag in category.groups } + held
                // A category of one row is a click for nothing: the row stays where it was.
                if (taken.size + groups.size < 2) continue
                categories += ActionGroup(group.kind, group.members, taken, inner = groups, heading = category.title, tag = category.tag)
                actions = actions.filterNot { it in taken || within.any { g -> it in g.actions } }
                made.removeAll(groups)
                inner = inner - held.toSet()
            }
        }
        if (made.isEmpty() && categories.isEmpty()) return if (inner == group.inner) group else group.copy(inner = inner)
        return group.copy(actions = actions, inner = categories + made + inner)
    }

    /**
     * User 2026-11-28: **the categories an element's actions stand under** — a task's own ([TASK_ACTION_CATEGORIES]); any
     * other kind's own few ([KIND_ACTION_CATEGORIES]), then the three every element shares ([SHARED_ACTION_CATEGORIES]).
     * What says what the element IS (its state, title, run) stays at the top, where it was.
     */
    fun actionCategoriesOf(kind: Kind): List<ActionCategory> =
        if (kind == Kind.Task) TASK_ACTION_CATEGORIES else KIND_ACTION_CATEGORIES[kind].orEmpty() + SHARED_ACTION_CATEGORIES

    /** User 2026-11-28: a kind's own categories, where its own settings are many ([actionCategoriesOf]). */
    val KIND_ACTION_CATEGORIES: Map<Kind, List<ActionCategory>> = mapOf(
        Kind.Alarm to listOf(
            ActionCategory(
                "alarm-when", "When it rings",
                listOf(AddedAction.AlarmTime, AddedAction.AlarmDays, AddedAction.AlarmRepeat, AddedAction.AlarmTimeNow),
            ),
            ActionCategory("alarm-how", "How it rings", listOf(AddedAction.AlarmRingsFor, AddedAction.AlarmAlert)),
        ),
        Kind.Timer to listOf(
            ActionCategory("timer-how", "How it rings", listOf(AddedAction.TimerRingsFor, AddedAction.TimerBelowZero, AddedAction.TimerAlert)),
        ),
        Kind.Reminder to listOf(
            ActionCategory(
                "reminder-when", "When it reminds",
                listOf(AddedAction.ReminderEvery, AddedAction.ReminderTime, AddedAction.ReminderTimeNow, AddedAction.ReminderConstraint),
            ),
        ),
        Kind.Quota to listOf(
            ActionCategory("quota-loop", "Its loop", listOf(AddedAction.QuotaLoop, AddedAction.QuotaRestarts, AddedAction.QuotaLoops)),
            ActionCategory("quota-moves", "When it moves", listOf(AddedAction.QuotaMovesOn, AddedAction.QuotaStillOn, AddedAction.QuotaResilience)),
        ),
        // User 2026-12-09: a category's rules, totals and goals are what the scheduler does with its tasks — one heading,
        // so its window reads at a glance as they grow.
        Kind.Category to listOf(
            ActionCategory(
                "category-scheduler", "What the scheduler does with its tasks",
                listOf(AddedAction.CategoryRules, AddedAction.CategoryAddRule, AddedAction.CategoryTimeTotal, AddedAction.CategoryWindowGoal, AddedAction.CategoryGoal),
            ),
        ),
        // What the plan is made by, its settings and its text in one place (the window's own view stays at the top).
        Kind.Calendar to listOf(
            ActionCategory(
                "calendar-plan", "How the plan is made",
                listOf(AddedAction.CalendarPlanTimeLimit, AddedAction.CalendarMinimumTimeWeight, AddedAction.CalendarRules, AddedAction.CalendarGeneratedScript),
            ),
        ),
        Kind.RestrictivePeriod to listOf(
            ActionCategory("period-notices", "Notifications", listOf(AddedAction.PeriodNotices, AddedAction.PeriodTellsTimeline, AddedAction.PeriodGuidesBlinks)),
        ),
    )

    /**
     * User 2026-11-28: **the categories every element shares**, the rows that stood as a dozen after its own settings: put
     * on the calendar; make, copy, delete; what it is filed under and what is written about it.
     */
    val SHARED_ACTION_CATEGORIES: List<ActionCategory> by lazy {
        listOf(
            ActionCategory(
                "calendar", "Calendar", listOf(AddedAction.PlaceOnCalendar, AddedAction.DragOnCalendar), groups = setOf(BLOCKS_GROUP),
            ),
            ActionCategory(
                "copy", "Copy, create & delete",
                AddedAction.entries.filter { it.label == "New" || it.label == "Duplicate" || it.label == "Delete" } +
                    AddedAction.PeriodReset,
                groups = setOf(DEEP_COPY_GROUP),
            ),
            ActionCategory(
                "filed", "Categories, parents & notes",
                listOf(AddedAction.ElementAddCategory, AddedAction.ElementRemoveCategory, AddedAction.ElementParents, AddedAction.ElementMd, AddedAction.ElementDisplayMode, AddedAction.ElementCallers, AddedAction.ElementAssociations, AddedAction.ElementAssociatedIn, AddedAction.ElementTitledLists, AddedAction.ElementTimers, AddedAction.ElementPriority),
                // (`docs/general/directed graph.md`: where it stands, and what stands under it)
                inner = listOf(
                    ActionCategory(
                        "graph", "Place in the graph",
                        listOf(AddedAction.ElementQuickAdd, AddedAction.ElementNever, AddedAction.ElementAllCategories, AddedAction.ElementSubList, AddedAction.ElementInCategory),
                    ),
                ),
            ),
        )
    }

    /** One category of an element's actions ([actionCategoriesOf]): its tag, its title, its rows, the tagged groups it holds, and the categories in it. */
    class ActionCategory(val tag: String, val title: String, val actions: List<AddedAction>, val groups: Set<String> = emptySet(), val inner: List<ActionCategory> = emptyList())

    /**
     * User 2026-11-28 (*"proper tree architectures … a new user … They don't know in advance where to look, and they don't
     * necessarily read fast"*): **a task's actions under a few plain categories, in order**, where they stood as 32 rows
     * in one list. Each names what the user is after, never how the app stores it: where the task is, when it is done,
     * how long it takes, how much it counts, what is under it, its labels, its copies. `TaskActionsTreeTest` walks them.
     */
    val TASK_ACTION_CATEGORIES: List<ActionCategory> = listOf(
        ActionCategory(
            "task-goto", "Open & go to",
            listOf(AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar, AddedAction.TaskEdit, AddedAction.ElementDisplayMode, AddedAction.ElementCallers),
        ),
        ActionCategory(
            "task-calendar", "Calendar",
            listOf(AddedAction.TaskStartNow, AddedAction.PlaceOnCalendar, AddedAction.DragOnCalendar, AddedAction.TaskResilience),
            groups = setOf(BLOCKS_GROUP),
        ),
        ActionCategory(
            "task-length", "How long it takes",
            listOf(AddedAction.TaskMinimumTime, AddedAction.TaskMinimumFormula, AddedAction.TaskScheduleUnit, AddedAction.TaskTimeTotal, AddedAction.TaskWindowGoal, AddedAction.ElementTimers),
        ),
        ActionCategory(
            "task-priority", "Priority & inputs",
            listOf(
                AddedAction.TaskRelativePriority, AddedAction.TaskPriorityWeights, AddedAction.TaskPresenceFormula, AddedAction.TaskInputs,
                AddedAction.TaskFulfilment, AddedAction.TaskFulfilledBy, AddedAction.TaskGoal,
            ),
        ),
        ActionCategory(
            "task-tree", "Sub-tasks & place in the tree",
            listOf(
                AddedAction.TaskChildren, AddedAction.TaskPaths, AddedAction.ElementParents, AddedAction.ElementAssociations, AddedAction.ElementAssociatedIn, AddedAction.ElementTitledLists, AddedAction.TaskAddUnder,
                AddedAction.TaskTreeName, AddedAction.TaskCollapseSubtrees, AddedAction.TaskAddDefaultSubtree,
                AddedAction.TaskDefaultSubtree,
            ),
        ),
        ActionCategory(
            "task-categories", "Categories",
            // User 2026-12-09: what a new user comes for first — give one, to the task or its whole branch — then take one
            // off; the occurrences' own categories ("Task cell categories") last.
            listOf(
                AddedAction.TaskAddCategory, AddedAction.TaskAddCategoryUnder, AddedAction.TaskRemoveCategory,
                AddedAction.TaskRemoveCategoryUnder, AddedAction.TaskCellCategories, AddedAction.ElementAllCategories, AddedAction.ElementSubList, AddedAction.ElementQuickAdd, AddedAction.ElementNever, AddedAction.ElementInCategory,
            ),
        ),
        // User 2026-12-01: what a NEW task starts with (its name's system, its categories) stands with making one.
        ActionCategory(
            "task-copy", "Copy, create & delete",
            listOf(AddedAction.TaskNew, AddedAction.TaskDuplicate, AddedAction.TaskCopyIds, AddedAction.TaskDelete),
            groups = setOf(DEEP_COPY_GROUP, DEFAULTS_GROUP),
        ),
    )

    /**
     * User rule 2026-11-25: **the groups made of a window's controls** — each a tag, its title and its rows, in order:
     * the deep copy window's ([DEEP_COPY_ACTIONS]) and the calendar block editors' ([BLOCK_ACTIONS]).
     */
    private val TAGGED_GROUPS: List<Triple<String, String, List<AddedAction>>>
        get() = listOf(
            Triple(DEEP_COPY_GROUP, DEEP_COPY_TITLE, DEEP_COPY_ACTIONS),
            Triple(BLOCKS_GROUP, BLOCKS_TITLE, BLOCK_ACTIONS),
        )

    /** The "Checked blocks" group: the list that checks the blocks, then the rows over them. */
    val BLOCK_ACTIONS: List<AddedAction>
        get() = listOf(AddedAction.CalendarBlocks) + BLOCK_EDIT_ACTIONS
    const val BLOCKS_GROUP: String = "blocks"
    const val BLOCKS_TITLE: String = "Checked blocks"

    /** User rule 2026-11-25: the id of the group tagged [tag] the section lists for [added], null where none. */
    fun taggedGroupId(added: List<Result>, tag: String): String? {
        fun find(group: ActionGroup): String? = if (group.tag == tag) group.id else group.inner.firstNotNullOfOrNull(::find)
        return addedActionGroups(added).firstNotNullOfOrNull(::find)
    }

    /** The id of the "Deep copy" group the section lists for [added] ([actionGroups]), null where it lists none. */
    fun deepCopyGroupId(added: List<Result>): String? = taggedGroupId(added, DEEP_COPY_GROUP)

    /**
     * User rule 2026-11-25: the id of the first row of the actions section showing [action] for [added] ([microGroupId]) —
     * what a window opened to show one action pins ([Config.pinnedActionRow]); null where no group lists it.
     */
    fun actionRowId(added: List<Result>, action: AddedAction): String? {
        fun find(group: ActionGroup): String? =
            if (action in group.actions) microGroupId(group, action) else group.inner.firstNotNullOfOrNull(::find)
        return addedActionGroups(added).firstNotNullOfOrNull(::find)
    }

    /** User rule 2026-11-25: the id of the first group of the actions section that holds the added element [key]. */
    fun groupIdOf(added: List<Result>, key: String): String? =
        addedActionGroups(added).firstOrNull { group -> group.members.any { keyOf(it) == key } }?.id

    /** The groups the actions section lists for [added], nothing filtered or sorted ([actionGroups]). */
    private fun addedActionGroups(added: List<Result>): List<ActionGroup> =
        actionGroups(actionsFor(addedActions("", Kind.entries.toSet(), actionKindsOf(added)), added), added)

    fun isSetAction(action: AddedAction): Boolean =
        action.section == null || action.section == Kind.AppSetting || action in SET_ACTIONS

    /** What an element's own group shows FIRST: where it stands now, before what it is called (user rule 2026-10-10). */
    private val LEADING_ACTIONS: List<AddedAction> =
        listOf(AddedAction.QuotaProgress, AddedAction.TimerRun, AddedAction.ChronoRun, AddedAction.AlarmOnOff)

    /**
     * User rule 2026-10-10: **the groups of the actions section, from the widest reach to the narrowest** — *"there
     * should be the action groups that include all the actions that can be applied to all the elements, then a group
     * for less elements and so on… when there are only two quota elements, there must be three groups: the one for both
     * quota (remove them from the list, default configurations for a quota element etc…), the one for the first quota
     * in the list (progression, title etc…) and the one for the second quota"*.
     *
     * [sections] is what [actionsFor] lists for [added]. Out of it:
     *  - **every added element**: the general actions, and what is said just below of a kind every element is;
     *  - **each kind holding several of them** (in a group of its own where they are not all of them): that kind's set actions
     *    ([isSetAction]); then **one field for all of them at once** — *"a title field to rename every added quota
     *    elements at the same time, among other things"*: every own action that is one field over the elements it is
     *    given (all but [PER_ELEMENT_ACTIONS]); then, inside the group, **the default configuration of the kind**
     *    ([ActionGroup.inner], user rule 2026-10-10: *"the first group should have the configurations for the default
     *    configurations of the quota elements"*) — unless its creation row is added, which then has its own group;
     *  - **each element**, in the list's order: its own configuration, what says where it stands first
     *    ([LEADING_ACTIONS]) — and the set actions of its kind when it is the only one of it.
     * **One element alone is one group**: its own configuration, then its kind's set actions, then the general ones.
     * **Every group of elements OPENS with "Open all" and "Remove from list"** ([AddedAction.OpenEach], user rule
     * 2026-10-13), acting on the group's own elements — an element's group and the lone element's included, which had
     * neither until then. It is a micro group like any other: the search bar sorts it with them
     * ([sortedByActionSearch]) — first is where it stands while the bar is empty.
     * A kind no added element is (the window of every configuration lists them all) keeps a group of its own, last.
     */
    /**
     * [config] once the arrow of the group [id] is pressed: retracted if it was open, open if it was retracted. The ids
     * of groups the section no longer lists ([listed] — an element taken off the list) are dropped on the way, so the
     * set never outgrows the section.
     */
    fun withActionGroupToggled(config: Config, id: String, listed: Set<String>): Config {
        val kept = config.toggledActionRows.filterTo(HashSet()) { it in listed }
        return config.copy(toggledActionRows = if (id in kept) kept - id else kept + id)
    }

    /**
     * User rule 2026-11-12: whether the row [id] of the actions section is open — closed by default, but a [top] row
     * while [Config.actionsExpanded] — once its arrow has been pressed ([Config.toggledActionRows]) the other way.
     */
    fun isActionRowOpen(config: Config, id: String, top: Boolean): Boolean =
        (top && config.actionsExpanded) != (id in config.toggledActionRows)

    /**
     * User rule 2026-11-25: **the rows from the top of the actions section down to the row [id]**, [id] last — the rows
     * that must be open for it to be listed ([actionListRows]: the same walk, whatever is open now), each with whether it
     * is a top row. Null where no row of [groups] is [id]: it cannot be reached by opening rows.
     */
    fun actionRowPath(groups: List<ActionGroup>, config: Config, id: String): List<Pair<String, Boolean>>? {
        fun inGroup(group: ActionGroup, top: Boolean, above: List<Pair<String, Boolean>>): List<Pair<String, Boolean>>? {
            val path = above + (group.id to top)
            if (group.id == id) return path
            for (entry in microGroups(group, "")) {
                when (entry) {
                    is MicroGroup.One -> if (microGroupId(group, entry.action) == id) return path + (id to false)
                    is MicroGroup.Inner -> inGroup(entry.group, false, path)?.let { return it }
                }
            }
            return null
        }
        for (group in groups) {
            if (config.actionsGrouped) {
                inGroup(group, true, emptyList())?.let { return it }
            } else {
                for (entry in microGroups(group, "")) {
                    when (entry) {
                        is MicroGroup.One -> if (microGroupId(group, entry.action) == id) return listOf(id to true)
                        is MicroGroup.Inner -> inGroup(entry.group, true, emptyList())?.let { return it }
                    }
                }
            }
        }
        return null
    }

    /**
     * User rule 2026-11-25: [config] with **its pinned row ([Config.pinnedActionRow]) and every row above it open**, where
     * [groups] can list it; null where there is no pinned row or no way to reach it. The rows stay as they were otherwise.
     */
    fun withPinnedActionRowOpen(config: Config, groups: List<ActionGroup>): Config? {
        val pinned = config.pinnedActionRow ?: return null
        // The row as pinned, else the same row in the group it moved to (it follows, and is pinned under its new id).
        val id = pinned.takeIf { actionRowPath(groups, config, it) != null } ?: followedActionRow(groups, pinned) ?: return null
        val path = actionRowPath(groups, config, id) ?: return null
        var toggled = config.toggledActionRows
        val opened = HashSet<String>()
        for ((row, top) in path) {
            if (!isActionRowOpen(config.copy(toggledActionRows = toggled), row, top)) {
                toggled = if (row in toggled) toggled - row else toggled + row
                opened += row
            }
        }
        // A pin naming an action stays the action's: the row it stands for moves with the added elements.
        val kept = if (pinned.startsWith(ANY_GROUP_PIN)) pinned else id
        return config.copy(toggledActionRows = toggled, pinnedActionRow = kept, pinOpenedRows = config.pinOpenedRows + opened)
    }

    /**
     * User rule 2026-11-26 (anomaly: an unpinned row stayed open once the added elements changed): [config] with **the rows
     * a pin opened closed again** ([Config.pinOpenedRows]) — but those on the path to the row pinned now, which it still
     * needs. What the added elements' change is, the rows the user opened by hand never are.
     */
    fun withPinOpeningsUndone(config: Config, groups: List<ActionGroup>): Config {
        if (config.pinOpenedRows.isEmpty()) return config
        val kept = config.pinnedActionRow
            ?.let { pinned -> actionRowPath(groups, config, pinned) ?: followedActionRow(groups, pinned)?.let { actionRowPath(groups, config, it) } }
            ?.mapTo(HashSet()) { it.first }
            .orEmpty()
        val undone = config.pinOpenedRows - kept
        return config.copy(toggledActionRows = config.toggledActionRows - undone, pinOpenedRows = config.pinOpenedRows - undone)
    }

    /**
     * User rule 2026-11-25 (anomaly, same day: the "Deep copy" row pinned in one task's window was not opened once a second
     * task was added — the group it stood in became the group of both, under another id): **the row [pinned] names, in
     * the group it is in now** — the same action, or the same tagged group ([ActionGroup.tag]), in the first group of the
     * same sort that lists it; null where none does. A group of elements of the same sort ("element", "kind", "all") is the
     * same place for an action listed once, in the widest group it applies to.
     */
    fun followedActionRow(groups: List<ActionGroup>, pinned: String): String? {
        if (pinned.startsWith(ANY_GROUP_PIN)) return widestActionRow(groups, pinned.removePrefix(ANY_GROUP_PIN))
        fun sortOf(groupId: String): String = groupId.substringBefore('/').let { if (it == "element" || it == "kind" || it == "all") "elements" else it }
        val action = pinned.takeIf { it.startsWith("action/") }?.substringAfterLast('/')
        val groupId = if (action != null) pinned.removePrefix("action/").substringBeforeLast('/') else pinned
        val sort = sortOf(groupId)
        // A group of elements itself is about those elements: another is no move of it.
        if (action == null && sort == "elements") return null
        fun find(group: ActionGroup): String? {
            if (sortOf(group.id) == sort) {
                if (action == null && group.id != pinned) return group.id
                if (action != null && group.actions.any { it.name == action }) return microGroupId(group, group.actions.first { it.name == action })
            }
            return group.inner.firstNotNullOfOrNull(::find)
        }
        return groups.firstNotNullOfOrNull(::find)
    }

    /**
     * User 2026-12-05 (*"If the user clicks on several elements … it does this but for the group involving as much row in
     * the added elements list of A as possible"*): **a pin naming an action, not a row** — [actionPin] — stands for the
     * action's row in the group of the most added elements that lists it ([widestActionRow]), whichever that is as the
     * added elements change; the pin itself stays the action's. What a context's default pins (the calendar's "add…":
     * "Add to the calendar"), where no row exists yet to name.
     */
    const val ANY_GROUP_PIN: String = "action/*/"

    /** The pin of [action] wherever it stands ([ANY_GROUP_PIN]). */
    fun actionPin(action: AddedAction): String = ANY_GROUP_PIN + action.name

    /**
     * The row of the action named [action] in the group of the most added elements that lists it, inside it at any depth
     * (a category's, "Calendar") — the first of the widest where several are as wide. Null where no group of added
     * elements lists it.
     */
    fun widestActionRow(groups: List<ActionGroup>, action: String): String? {
        fun find(group: ActionGroup): String? =
            group.actions.firstOrNull { it.name == action }?.let { microGroupId(group, it) } ?: group.inner.firstNotNullOfOrNull(::find)
        return groups.filter { it.members.isNotEmpty() }.sortedByDescending { it.members.size }.firstNotNullOfOrNull(::find)
    }

    /** The row [config]'s pin opens among [groups]: the pinned row, or the row an [actionPin] stands for there. */
    fun pinnedRowOf(config: Config, groups: List<ActionGroup>): String? =
        config.pinnedActionRow?.let { pinned -> if (pinned.startsWith(ANY_GROUP_PIN)) followedActionRow(groups, pinned) else pinned }

    /**
     * User 2026-12-05: [added] once [keys] are clicked with "A click adds the row" on ([Config.clickAdds]): one key
     * clicked is taken out if it was added, else added at the end; several (a Shift+click's range) are all added.
     */
    fun withClicked(added: List<String>, keys: List<String>): List<String> {
        val one = keys.distinct().singleOrNull()
        return if (one != null && one in added) added - one else withAdded(added, keys)
    }

    /**
     * User 2026-12-09: [config] once its added elements are [added] ([Config.pinWhen]): **the action of the first rule that
     * holds pinned** ([actionPin], wherever its row stands), and **a pin one of its rules set unpinned where none holds**.
     * A pin of a row by hand, or of an action no rule names, is left as it is while no rule holds.
     */
    fun withConditionalPins(config: Config, added: List<Result>): Config {
        if (config.pinWhen.isEmpty()) return config
        val holding = config.pinWhen.firstOrNull { it.holds(added) }
        val next = when {
            holding != null -> actionPin(holding.action)
            config.pinWhen.any { config.pinnedActionRow == actionPin(it.action) } -> null
            else -> return config
        }
        return if (next == config.pinnedActionRow) config else config.copy(pinnedActionRow = next)
    }

    /** User rule 2026-11-25: [config] with [id] the pinned row of its actions section (the one before unpinned), or none. */
    fun withActionRowPinned(config: Config, id: String?): Config = config.copy(pinnedActionRow = id)

    /**
     * User rule 2026-11-01, **a new element added to a window, and the added elements' "show only its actions"** (the same
     * rule since 2026-11-02): [config] with **only the macro groups holding [element] open**, every other retracted, and the
     * id of the first of them (what the section scrolls to). What is inside the groups stays as the user left it. Null where
     * no group holds it.
     */
    fun withOnlyGroupsOf(config: Config, added: List<Result>, element: Result): Pair<Config, String>? {
        val groups = actionGroups(actionsFor(addedActions(config.actionQuery, Kind.entries.toSet(), actionKindsOf(added)), added), added)
        val key = keyOf(element)
        val its = groups.filter { group -> group.members.any { keyOf(it) == key } }
        val first = its.firstOrNull() ?: return null
        val macro = groups.mapTo(HashSet()) { it.id }
        val inside = listedGroupIds(groups) - macro
        // The groups holding it open, every other closed: each written as a toggle where that is not the default.
        val open = its.mapTo(HashSet()) { it.id }
        val toggled = macro.filter { (it in open) != config.actionsExpanded } + config.toggledActionRows.filter { it in inside }
        return config.copy(toggledActionRows = toggled.toSet()) to first.id
    }

    /**
     * How well an action's title answers the actions section's search bar: 0 = the same words, 1 = starts with it,
     * 2 = contains it, 3 = holds every word of it somewhere ("add to calendar" finds "Add to the calendar"); null =
     * does not answer. A blank search answers nothing, so nothing is moved.
     */
    fun actionSearchRank(title: String, search: String): Int? {
        val q = search.trim().lowercase()
        if (q.isEmpty()) return null
        matchRank(title, q)?.let { return it }
        val t = title.lowercase()
        val words = q.split(' ', '\t').filter { it.isNotEmpty() }
        return if (words.isNotEmpty() && words.all { it in t }) 3 else null
    }

    /**
     * User rule 2026-10-11: *"The search bar sorts the micro groups by the matching of the micro group titles, but
     * doesn't sort the macro groups."* — [actions] (one macro group's micro groups) with those that answer [search]
     * first, the best answer first (a title before any other text of the action, [actionSearchRank]); the rest after
     * them, and every tie, in the order they stood in. EVERY micro group is sorted, the group's "Open all" / "Remove
     * from list" included (user rule 2026-10-13: *"a micro group like any other, so it should be affected by the search
     * bar matching sort"* — it was held first whatever the bar held for a few hours that day).
     */
    fun sortedByActionSearch(actions: List<AddedAction>, search: String): List<AddedAction> {
        if (search.isBlank()) return actions
        return actions.sortedBy { actionSearchRank(it, search) ?: Int.MAX_VALUE }
    }

    /**
     * User rule 2026-10-11: *"The search bar in the action bar sort the micro groups with any text, not just the title
     * of the micro groups. But only the microgroup are sorted, not inside the microgroups."* — how well the action
     * [action] answers [search]: by its title first ([actionSearchRank] of the label, 0–3), else by ANY text it shows
     * ([actionSearchWords]: 4 = it holds the search as typed, 5 = it holds every word of it); null = no text of it
     * answers. A title always beats a text inside, so "ends" still puts an action CALLED that before one with an
     * "ends" field. Nothing inside an action is reordered: the rank is the action's.
     */
    fun actionSearchRank(action: AddedAction, search: String): Int? {
        actionSearchRank(action.label, search)?.let { return it }
        val q = search.trim().lowercase()
        if (q.isEmpty()) return null
        val text = actionSearchWords(action).lowercase()
        if (text.isEmpty()) return null
        if (q in text) return 4
        val words = q.split(' ', '\t').filter { it.isNotEmpty() }
        return if (words.isNotEmpty() && words.all { it in text }) 5 else null
    }

    /**
     * **The texts an action shows under its title** — its buttons, the labels of its fields, its notes — for the
     * actions section's search bar ([actionSearchRank]). Kept here, beside the titles, because the search is the
     * domain's: an editor that gains a button or a label gains its word here (`SearchAddedElementsTest`). NOT in it:
     * what depends on the account — the names of the added elements, of their blocks, the values in the fields.
     */
    fun actionSearchWords(action: AddedAction): String =
        when (action) {
            AddedAction.OpenEach -> "open all remove from list"
            AddedAction.ClearList -> "remove all"
            AddedAction.CreationSearchAll -> "every search"
            AddedAction.PlaceOnCalendar -> "starts ends day at now right-click time after the start ends on add default length"
            AddedAction.DragOnCalendar -> "drag hold the button block follows the pointer"
            AddedAction.CalendarBlocks -> "choose blocks select all remove drag on the calendar starts ends at day"
            AddedAction.TaskMinimumTime -> "min minutes apply"
            AddedAction.TaskStartNow -> "start"
            AddedAction.TaskEdit -> "edit"
            AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar -> "go"
            AddedAction.TaskCopyIds -> "copy"
            AddedAction.TaskDeepCopy -> "deep copy clipboard"
            AddedAction.TaskRelationKeep -> "keep file first section"
            AddedAction.DefaultSubtreeApplied -> "default sub-tree applied switch on off new task"
            AddedAction.DefaultSubtreeTree -> "default sub-tree template tree rows switch new task id mirror"
            AddedAction.BlockTask -> "task of the checked blocks change new task"
            AddedAction.BlockPins -> "pins existence position spanning distance"
            AddedAction.BlockRepeat -> "repeat every days pattern recurs"
            AddedAction.BlockOpenBounds -> "open bound infinite past future period"
            AddedAction.BlockReminderTag -> "reminder tag done checked pinned"
            AddedAction.BlockCategories -> "categories category label interval give take off"
            AddedAction.TaskRelationDrop -> "strike off remove weight table row"
            AddedAction.DeepCopyMaxDepth -> "deep copy maximum depth levels"
            AddedAction.DeepCopyWholeSubtree -> "deep copy entire sub-tree unlimited"
            AddedAction.DeepCopyIds, AddedAction.DeepCopyTitles, AddedAction.DeepCopyWeightTables, AddedAction.DeepCopyPercentages,
            AddedAction.DeepCopyMinimumTime, AddedAction.DeepCopyText -> "deep copy"
            AddedAction.DeepCopyExcludeTitle -> "deep copy exclude title"
            AddedAction.DeepCopyPath -> "deep copy path deepest"
            AddedAction.DeepCopyReset -> "deep copy reset"
            AddedAction.TaskCollapseSubtrees -> "collapse"
            AddedAction.TaskAddDefaultSubtree -> "add default sub-tree"
            AddedAction.TaskDefaultSubtree -> "open default sub-tree template window"
            AddedAction.TaskChildren -> "children sub-tree cells edit rename change task id switch"
            AddedAction.TaskResilience -> "period apply"
            AddedAction.TaskScheduleUnit -> "apply"
            AddedAction.ElementMd -> "md markdown text notes note add associate dissociate"
            AddedAction.ElementDisplayMode -> "display mode check box checkbox tick row drawn"
            AddedAction.ElementAssociations -> "associated with associate dissociate link linked related relation"
            AddedAction.ElementAssociatedIn -> "associated with elements that have this one associations list link linked related reverse"
            AddedAction.ElementTitledLists -> "list lists of elements title titled own named collection group add new"
            AddedAction.ElementAllCategories -> "categories category add remove task element dag tree"
            AddedAction.ElementSubList -> "category sub-list siblings group dag tree associated node forbidden mid-node between"
            AddedAction.ElementQuickAdd -> "quick add a child children direct parent under below formula graph tree"
            AddedAction.ElementNever -> "formula never above below direct parent or and no anti-category anti-sub anti category categories sub forbidden not ascendants descendants graph tree allow allows other others option characteristics match only"
            AddedAction.ElementInCategory -> "members elements in category contains holds list add remove dag tree"
            AddedAction.ElementPriority -> "priority value percentage share importance"
            AddedAction.ElementTimers -> "timers timer countdown add new run start"
            AddedAction.ElementCallers -> "windows pop-up window caller opens arrow percentage button blank row search configuration sections header"
            AddedAction.MdText -> "md markdown text notes edit"
            AddedAction.MdAssociated -> "associated with elements dissociate"
            AddedAction.MdAskClaude -> "claude code ask questions ai graph links children folder files terminal open obsidian"
            AddedAction.TaskPriorityWeights -> "priority weights table weight columns chart share sub-list absolute priority"
            AddedAction.TaskRelativePriority -> "relative priority manager percentage relative to ancestor chains pins absolute priority"
            AddedAction.TaskPresenceFormula -> "presence ratio target evolutions tasks relative to parent distance time periods formula categories new"
            AddedAction.TaskMinimumFormula -> "minimum length target time periods formula evolution ramp date"
            AddedAction.TaskInputs -> "inputs numeric integer field formula variable add remove"
            AddedAction.TaskTreeName -> "rename tree name apply"
            // User 2026-12-01: what a new user types for the name, the naming system and the token gate.
            AddedAction.TaskName -> "rename title default name back to the default name"
            AddedAction.TaskNewName -> "default naming system new task name default of its default level template number {n} back to its default"
            AddedAction.TaskNewCategories -> "default categories of a new task can use token"
            AddedAction.CategoryQuotasProgressOn -> "quota quotas token limits progress progression only on tasks gate can use token claude gemini"
            AddedAction.CategoryStopsQuotas -> "quota quotas token limits stop stops stand still pause can't cannot use claude gemini"
            AddedAction.TaskAddCategory -> "can't cannot use gemini can use token label"
            AddedAction.AlarmOnOff, AddedAction.AlarmRepeat, AddedAction.TimerBelowZero -> "on off"
            AddedAction.AlarmTimeNow, AddedAction.ReminderTimeNow -> "now"
            AddedAction.AlarmTime -> "time date day once one-off right-click"
            AddedAction.SoundVolume -> "sound %"
            AddedAction.ClaudeSoundsVolume -> "sound volume % chime ring done waiting voice"
            AddedAction.TimerRun -> "start pause reset all elapsed ends day"
            AddedAction.TimerEnds -> "ends end would time day"
            AddedAction.TimerElapsed -> "elapsed run time"
            AddedAction.TimerCountdownHours, AddedAction.TimerCountdownMinutes, AddedAction.TimerCountdownSeconds -> "countdown left run time"
            AddedAction.ChronoRun -> "start resume pause reset all compact expand"
            AddedAction.TimerLowestCountdown -> "timers select all start pause reset all elapsed ends day run"
            AddedAction.ChronoHighestCount -> "chronos select all start pause reset all run compact expand"
            AddedAction.TaskNew, AddedAction.CategoryNew, AddedAction.PeriodNew, AddedAction.AlarmNew, AddedAction.TimerNew,
            AddedAction.ChronoNew, AddedAction.ReminderNew, AddedAction.QuotaNew, AddedAction.ShortcutNew,
            AddedAction.WorkplaceNew, AddedAction.MdNew, AddedAction.AudioNew, AddedAction.PlaylistNew -> "new create"
            AddedAction.AudioTitle, AddedAction.PlaylistTitle -> "name rename"
            AddedAction.AudioSource -> "youtube link url save download this device"
            AddedAction.AudioCut -> "cut trim remove start beginning ending end"
            AddedAction.AudioListen -> "play pause resume stop hear"
            AddedAction.AudioPlaylists -> "add to playlist new playlist"
            AddedAction.PlaylistPlay -> "play pause resume next stop earbuds"
            AddedAction.PlaylistAudios -> "add remove order up audios songs"
            AddedAction.PlaylistRandom -> "random shuffle order"
            AddedAction.PlaylistEarbuds -> "earbuds headphones ears bluetooth"
            AddedAction.BedtimeControl -> "sleep time bedtime close app bluetooth wifi battery every device phone only off"
            AddedAction.WorkplaceTitle -> "name rename"
            AddedAction.WorkplaceOsChoice -> "os windows 11 system"
            AddedAction.WorkplaceWindows -> "file explorer vs code visual studio claude code cmd terminal tab path folder add remove default"
            AddedAction.WorkplaceApply -> "open run start"
            AddedAction.ShortcutChord -> "set rebind reset remove press a chord ctrl shift alt"
            AddedAction.ShortcutWindow -> "choose a window"
            AddedAction.TaskDuplicate, AddedAction.CategoryDuplicate, AddedAction.PeriodDuplicate, AddedAction.AlarmDuplicate,
            AddedAction.TimerDuplicate, AddedAction.ChronoDuplicate, AddedAction.ReminderDuplicate, AddedAction.QuotaDuplicate,
            AddedAction.WorkplaceDuplicate, AddedAction.MdDuplicate, AddedAction.AudioDuplicate, AddedAction.PlaylistDuplicate -> "duplicate copy"
            AddedAction.HistoryRules -> "copy the set of rules"
            AddedAction.HistoryInformation -> "copy all"
            AddedAction.TaskFulfilment -> "tasks add a task fulfils"
            AddedAction.TaskFulfilledBy -> "set holds"
            AddedAction.QuotaProgress -> "due by now loop renewal"
            AddedAction.QuotaLookTimes -> "in 5h hours from now later on the date days from today day at the time it is now due by then loop renewal add a time"
            AddedAction.QuotaAmount -> "amount unit apply"
            AddedAction.QuotaLoop -> "week day starts at ends after the start ends on repeats times without end mon tue wed thu fri sat sun"
            AddedAction.QuotaMovesOn -> "looks for counts progress progression only on during tasks category title tree period block search filter condition anything"
            AddedAction.QuotaStillOn -> "looks for stop stops pause not without can't cannot use tasks category title tree period block search filter condition anything"
            AddedAction.QuotaRestarts -> "runs from 0 to 100 % in a period"
            AddedAction.QuotaResilience -> "resilience values 100 % in every period not at 100 %"
            AddedAction.QuotaLoops -> "loop restarts ends day at regular end add a loop"
            AddedAction.TaskCellCategories -> "task cell categories place"
            AddedAction.TaskPaths -> "place open task tree"
            AddedAction.CategoryKind -> "carried by task cells carried by task ids"
            AddedAction.CategoryName -> "unique rename"
            AddedAction.CategoryRules, AddedAction.CategoryAddRule -> "rule label"
            AddedAction.AlarmDelete, AddedAction.TimerDelete, AddedAction.ChronoDelete, AddedAction.QuotaDelete,
            AddedAction.WorkplaceDelete, AddedAction.MdDelete, AddedAction.AudioDelete, AddedAction.PlaylistDelete, AddedAction.PresenceEvolutionDelete, AddedAction.MinimumEvolutionDelete,
            AddedAction.ReminderDelete, AddedAction.CategoryDelete, AddedAction.PeriodDelete, AddedAction.ShortcutDelete,
            AddedAction.TaskDelete -> "delete remove bin wipe erase for good"
            AddedAction.TimerAlert, AddedAction.ReminderAlert, AddedAction.AlarmAlert -> "alert sound voice notify vibrate"
            AddedAction.ReminderConstraint -> "choose none"
            AddedAction.PeriodDrawing -> "period"
            AddedAction.PeriodNotices -> "notification notify alert remind warn ahead advance"
            AddedAction.PeriodTellsTimeline -> "notification notify timeline tasks during after next list what comes"
            AddedAction.PeriodEyeGoals -> "eye break rest strain how often how long length hour minutes figures frequency constraint blinks a day"
            AddedAction.PeriodGuidesBlinks -> "blink squeeze eyes exercise sound tones notification"
            AddedAction.NotificationCalendar -> "open a calendar with these notifications chips"
            AddedAction.PeriodSleepSchedule ->
                "wake up go to bed stop screens goal time date total sleep time no screen before bed"
            AddedAction.PeriodTaskSearch -> "search the tasks"
            AddedAction.PeriodReset -> "reset"
            AddedAction.PromptText, AddedAction.AnswerText, AddedAction.ReasoningText -> "text content copy read"
            AddedAction.AnswerPrompt, AddedAction.ReasoningPrompt -> "prompt question asked copy"
            AddedAction.PromptSession, AddedAction.AnswerSession, AddedAction.ReasoningSession ->
                "project session title id date file copy"
            AddedAction.ClaudeLogsDirectory -> "folder path read refresh load"
            AddedAction.ConfigurationStates -> "window id open saved value filter sort"
            AddedAction.ConfigurationContextStates -> "context default menu drop-down on off state value"
            AddedAction.OptionPresences -> "default presences contexts menus where found listed entries"
            AddedAction.ElementPresses -> "click double-click right-click ctrl shift enter press hold drag hover behaviour behavior context"
            AddedAction.ActionContexts -> "context state elements same value group"
            AddedAction.MuteSwitch -> "silence quiet sound voice ring alarm notification off on"
            else -> ""
        }

    /** What the actions section's search bar holds when the window is opened by the calendar's "add…". */
    const val CALENDAR_ADD_ACTION_SEARCH: String = "add to calendar"

    /**
     * **One micro group of a group of elements**: one action, or a group of actions inside it (the default configuration
     * of a kind, [ActionGroup.inner]) — what the section draws, in [microGroups]' order.
     */
    sealed interface MicroGroup {
        data class One(val action: AddedAction) : MicroGroup

        data class Inner(val group: ActionGroup) : MicroGroup
    }

    /**
     * The micro groups of [group] in the order the section draws them: its actions, then the groups inside it — and, with
     * text in the section's search bar, those that answer it first, the best first (user rule 2026-10-18: *"I typed
     * 'default' in the search bar of the action section, but it doesn't bring up the default configurations micro
     * group"* — it stood after every action whatever the bar held). A group inside answers by its title like an action
     * ([actionSearchRank], 0–3), else by an action of it, which is a text inside it (4–5: a title always beats a text
     * inside, user rule 2026-10-11). Stable: every tie keeps its place.
     */
    fun microGroups(group: ActionGroup, search: String): List<MicroGroup> {
        val all = group.actions.map { MicroGroup.One(it) } + group.inner.map { MicroGroup.Inner(it) }
        if (search.isBlank()) return all
        fun rank(micro: MicroGroup): Int? =
            when (micro) {
                is MicroGroup.One -> actionSearchRank(micro.action, search)
                is MicroGroup.Inner ->
                    actionSearchRank(micro.group.title, search)
                        ?: micro.group.actions.mapNotNull { actionSearchRank(it, search) }.minOrNull()?.coerceAtLeast(4)
            }
        return all.sortedBy { rank(it) ?: Int.MAX_VALUE }
    }

    /**
     * What the expansion arrow of ONE action's micro group in [group] is remembered under ([Config.collapsedActionGroups])
     * — user rule 2026-10-18: *"every micro group retracts"*, as the groups did. Its group's id and the action's name, so
     * the same action in another group (another element's) is retracted on its own.
     */
    fun microGroupId(group: ActionGroup, action: AddedAction): String = "action/" + group.id + "/" + action.name

    /**
     * User 2026-12-05 (*"the three lists of a search window are supposed to be a single unified code, with simply different
     * contexts associated to them"*): **where "Actions of the elements added in window" reads its rows**
     * ([Filters.actionsOf]) - the elements added there ([added]) and the configuration laying their actions out
     * ([layout]: its actions' filter, grouped or not, the open rows, its bar). The groups ([groups], [shownActionGroups])
     * and their rows ([baseRows], [actionListRows]) are made here alone, once; [rows] are those with what an open action
     * lists under it ([decorated]: drawn by the section, as an open element's children are). [sections]: the actions
     * offered, null for every action of the added elements' kinds (the Added elements configurations window narrows them
     * by its own types).
     */
    class ActionsSource private constructor(
        val added: List<Result>,
        val layout: Config,
        private val made: Lazy<Pair<List<ActionGroup>, List<ActionListRow>>>,
        private val decorate: (List<ActionListRow>) -> List<ActionListRow>,
    ) {
        constructor(
            added: List<Result>,
            layout: Config,
            sections: List<Pair<Kind?, List<AddedAction>>>? = null,
            claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
            /** User 2026-12-16: the account the groups of elements sharing a value are read in ([valueGroups]); null: none. */
            values: SchedulerState? = null,
            /** The account's defaults, where the user laid out the elements' action rows ([ElementActionRows]). */
            laidOut: List<ContextDefault> = emptyList(),
        ) : this(
            added,
            layout,
            lazy {
                val offered = sections ?: actionsFor(addedActions(layout.actionQuery, Kind.entries.toSet(), actionKindsOf(added)), added)
                val groups = shownActionGroups(offered, added, layout, claudeLogs, values, laidOut)
                groups to actionListRows(groups, layout)
            },
            { it },
        )

        val groups: List<ActionGroup> get() = made.value.first
        val baseRows: List<ActionListRow> get() = made.value.second
        val rows: List<ActionListRow> by lazy { decorate(baseRows) }

        /** The same source, its rows with what [with] adds to them (an open action's rows, a row's warning). */
        fun decorated(with: (List<ActionListRow>) -> List<ActionListRow>): ActionsSource = ActionsSource(added, layout, made, with)
    }

    /** An action row ([ActionListRow]) as a row of the list: its key, its title, the elements it acts on. */
    fun actionResultOf(row: ActionListRow): ItemResult = ItemResult(Kind.Action, row.key, row.title, row.detail)

    /**
     * User rule 2026-11-12: **a row of the actions section's Search window** — a group's heading ([action] null) or one
     * action of [group] — by its [key] (the arrow's id, [ActionGroup.id] or [microGroupId], made unique), named [title],
     * [detail] saying the elements it acts on where no group row says it, [depth] levels in, [open] by its arrow
     * ([isActionRowOpen]).
     */
    data class ActionListRow(
        val key: String,
        val id: String,
        val title: String,
        val detail: String,
        val depth: Int,
        val open: Boolean,
        val group: ActionGroup,
        val action: AddedAction?,
        /**
         * User rule 2026-11-26 (*"In 'Contexts and states', it doesn't really seem to be real rows … there should be three
         * rows, each with two children … when it can be rows it must be rows"*): a row an open action lists under it
         * ([SubRow]). Null: a group or an action.
         */
        val sub: SubRow? = null,
        /**
         * User rule 2026-11-26: what is wrong with what the row holds — a "Contexts and states" with elements in no pair
         * ([contextsIncompleteWarning]), a selector's elements, a goal. The row is drawn red, its warning on it, why in its
         * info bubble ([RowProblem], the one shape). Null: nothing is.
         */
        val problem: RowProblem? = null,
        /**
         * User 2026-12-09 (*"they must not be expanded by default, and only 1 line of height"*): the names its title lists —
         * a pair's elements — drawn on ONE line, as many whole names as fit then "and N more" (user's choice that day).
         * Null: [title] as it is.
         */
        val names: List<String>? = null,
    )

    /**
     * A row an open action lists under it (user rule 2026-11-26: *"when it can be rows it must be rows"*) — "Contexts and
     * states", "State in each context", "Clicks and keys", "Default presences": [hasContent] while it draws controls under it.
     */
    data class SubRow(
        val hasContent: Boolean,
        /**
         * User 2026-11-26 (*"Put the contexts selector field after 'contexts', instead of having to expand 'Contexts' to get
         * to the field. Same thing for 'states' and elsewhere in the app that is adequate"*): its controls are drawn on the
         * row itself, after its title — a row with controls and no rows under it. It has no arrow.
         */
        val inline: Boolean = false,
        /** User 2026-12-09: closed until opened — a pair of "every element's value" (*"they must not be expanded by default"*). */
        val closedByDefault: Boolean = false,
        /**
         * User 2026-12-13 (*"shows the text content of a md file not in a row child to 'v Text', but inside the same row"*):
         * **the child row an open row's controls are** — its controls alone, no title, no arrow. What an arrow opens is
         * always rows under its row, never the row grown.
         */
        val body: Boolean = false,
    )

    /**
     * User rule 2026-11-12: **the rows of the actions section, in order**, as its Search window lists them — what it drew
     * itself until then, the same order and the same open rule. Grouped ([Config.actionsGrouped]): each group a row whose
     * children are its micro groups ([microGroups]) — an action, or a group inside it with its own actions — every row
     * closed by default, but a top row while [Config.actionsExpanded]. Not grouped: every action a top row, naming the
     * elements it acts on, a group inside a group still a row of its own. Only what an open row holds is listed.
     */
    fun actionListRows(groups: List<ActionGroup>, config: Config, expandAll: Boolean = false): List<ActionListRow> {
        val search = if (config.actionSearchSortsOnly) config.actionSearch else ""
        val out = ArrayList<ActionListRow>()
        val seen = HashSet<String>()
        // Two groups sharing an id (an element added twice by an older build) must not share a row.
        fun unique(id: String): String {
            var key = id
            var n = 1
            while (!seen.add(key)) key = id + "#" + n++
            return key
        }
        fun actionRow(group: ActionGroup, action: AddedAction, depth: Int, top: Boolean, about: String) {
            val id = microGroupId(group, action)
            out += ActionListRow(unique(id), id, action.label, about, depth, isActionRowOpen(config, id, top), group, action)
        }
        fun groupRow(group: ActionGroup, depth: Int, top: Boolean) {
            val open = isActionRowOpen(config, group.id, top)
            out += ActionListRow(unique(group.id), group.id, group.title, "", depth, open, group, null)
            // [expandAll]: every row, open or closed — what a row's deep copy copies (user 2026-11-27).
            if (!open && !expandAll) return
            for (entry in microGroups(group, search)) {
                when (entry) {
                    is MicroGroup.One -> actionRow(group, entry.action, depth + 1, top = false, about = "")
                    is MicroGroup.Inner -> groupRow(entry.group, depth + 1, top = false)
                }
            }
        }
        for (group in groups) {
            if (config.actionsGrouped) {
                groupRow(group, 0, top = true)
            } else {
                for (entry in microGroups(group, search)) {
                    when (entry) {
                        is MicroGroup.One -> actionRow(group, entry.action, 0, top = true, about = group.title)
                        is MicroGroup.Inner -> groupRow(entry.group, 0, top = true)
                    }
                }
            }
        }
        return out
    }

    /**
     * Every arrow the section shows for [groups] — each group, each group inside one, and each action's micro group in
     * both ([microGroupId]): what [withActionGroupToggled] keeps of the retracted ones.
     */
    fun listedGroupIds(groups: List<ActionGroup>): Set<String> {
        val out = HashSet<String>()
        fun walk(group: ActionGroup) {
            out += group.id
            group.actions.forEach { out += microGroupId(group, it) }
            group.inner.forEach(::walk)
        }
        groups.forEach(::walk)
        return out
    }

    /**
     * [actionGroups] with each group's actions sorted by the section's search bar ([sortedByActionSearch]) — and, user
     * rule 2026-11-02, **the contents of the added elements that hold [search] first** ([contentsGroups]): a word the
     * rows do not show is looked for here, so it is what the section opens on. It is the one exception to "the bar moves
     * no group": what moves is an action, out of each element's group into a group before them, and it hides nothing.
     */
    fun actionGroups(
        sections: List<Pair<Kind?, List<AddedAction>>>,
        added: List<Result>,
        search: String,
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        /** User 2026-12-16: the account the groups of shared values are read in ([valueGroups]); null: none. */
        values: SchedulerState? = null,
        /** How the user laid the elements' rows out ([ElementActionRows]); [kept] is never hidden. */
        laidOut: List<ContextDefault> = emptyList(),
        kept: AddedAction? = null,
    ): List<ActionGroup> {
        val groups = ElementActionRows.laidOut(actionGroups(sections, added, values), laidOut, kept)
        if (search.isBlank()) return groups
        fun sorted(group: ActionGroup): ActionGroup =
            group.copy(actions = sortedByActionSearch(group.actions, search), inner = group.inner.map(::sorted))
        val listed = sections.flatMapTo(HashSet()) { it.second }
        val contents = contentsGroups(added, search, claudeLogs, listed)
        val moved = contents.mapTo(HashSet()) { it.id.removePrefix("contents/") }
        fun without(group: ActionGroup): ActionGroup {
            val element = group.members.singleOrNull()?.takeIf { group.element && keyOf(it) in moved } ?: return group
            return group.copy(actions = group.actions.filterNot { it == contentActionOf(element.kind) })
        }
        return contents + groups.map { sorted(without(it)) }
    }

    /**
     * User rule 2026-11-12: **the groups the actions section lists for [config]** — [actionGroups] sorted by its search
     * bar, and, unless the bar sorts only ([Config.actionSearchSortsOnly]), filtered as a search is: an action listed
     * only if it answers ([actionSearchRank]), a group only while one of its actions or of its inner groups does — or
     * its own title does, and then all of it. A group of contents ([ActionGroup.contents]) is there because it answered.
     */
    fun shownActionGroups(
        sections: List<Pair<Kind?, List<AddedAction>>>,
        added: List<Result>,
        config: Config,
        claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
        values: SchedulerState? = null,
        laidOut: List<ContextDefault> = emptyList(),
    ): List<ActionGroup> {
        val search = config.actionSearch
        // A window pinned on an action (a percentage's pop-up) is about it: hidden elsewhere, it is listed there.
        val kept = AddedAction.entries.firstOrNull { config.pinnedActionRow == actionPin(it) }
        val groups = actionGroups(sections, added, search, claudeLogs, values, laidOut, kept)
        if (config.actionSearchSortsOnly || search.isBlank()) return groups
        fun filtered(group: ActionGroup): ActionGroup? {
            if (group.contents || actionSearchRank(group.title, search) != null) return group
            val inner = group.inner.mapNotNull(::filtered)
            val actions = group.actions.filter { actionSearchRank(it, search) != null }
            return if (actions.isEmpty() && inner.isEmpty()) null else group.copy(actions = actions, inner = inner)
        }
        return groups.mapNotNull(::filtered)
    }

    /**
     * The action that shows an element's whole content, where its row shows only a part of it: what a search can find
     * and the row not show. A kind whose search reads more than its row gains its action here.
     */
    private fun contentActionOf(kind: Kind): AddedAction? =
        when (kind) {
            Kind.ClaudePrompt -> AddedAction.PromptText
            Kind.ClaudeAnswer -> AddedAction.AnswerText
            Kind.ClaudeReasoning -> AddedAction.ReasoningText
            else -> null
        }

    /**
     * One group per element of [added] whose content holds every term of [search] (the logs' one match,
     * [ClaudeLogSearch]), in the list's order, holding the action that shows it — a [listed] one only, so the actions'
     * filter still narrows them. One group each, not one for them all: the section is lazy by group, and a keystroke
     * over hundreds of long texts must lay out the ones on screen. No "Open all" in them: they are what it says, no more.
     */
    private fun contentsGroups(added: List<Result>, search: String, claudeLogs: ClaudeLogCatalog, listed: Set<AddedAction>): List<ActionGroup> {
        val terms = ClaudeLogSearch.terms(search)
        if (terms.isEmpty()) return emptyList()
        return added.mapNotNull { row ->
            val action = contentActionOf(row.kind)?.takeIf { it in listed } ?: return@mapNotNull null
            val found = (row as? ItemResult)?.let { claudeLogs.find(it.id) } ?: return@mapNotNull null
            if (ClaudeLogSearch.matches(found.second, terms)) ActionGroup(row.kind, listOf(row), listOf(action), contents = true) else null
        }
    }

    fun actionGroups(
        sections: List<Pair<Kind?, List<AddedAction>>>,
        added: List<Result>,
        /** User 2026-12-16: the account the values are read in, for the groups of shared values ([valueGroups]); null: none. */
        values: SchedulerState? = null,
    ): List<ActionGroup> =
        groupedActions(sections, added, values).map(::withDeepCopyGroup)

    /**
     * User 2026-12-16 (*"in the group that involves the three timers, if one of the timers has a different minute count, the
     * minute field is empty there. If timer A and B suddenly share the same minute count but not timer C, and there was no
     * group involving only timer A and B, then this group is created"*): **a group of the elements of a kind that share a
     * value** the others of the kind do not — for every value of the kind ([isValueAction], a timer's countdown fields
     * included), its elements gathered by the value they hold in [state]; each set of two or more, fewer than the kind's
     * added elements and no group yet ([taken]), is a group, its actions those of a group of the kind ([about]), saying what
     * they share ([ActionGroup.shares]). A value read to the second as time passes ([NO_VALUE_GROUP_ACTIONS]) makes none.
     */
    private fun valueGroups(
        reached: List<Pair<Kind?, List<AddedAction>>>,
        membersOf: (Kind?) -> List<Result>,
        taken: MutableSet<Set<String>>,
        state: SchedulerState,
        about: (List<AddedAction>) -> List<AddedAction>,
    ): List<ActionGroup> {
        val made = LinkedHashMap<Set<String>, Pair<List<Result>, MutableList<String>>>()
        for ((kind, actions) in reached) {
            if (kind == null) continue
            val members = membersOf(kind)
            if (members.size < 3) continue
            val kindValues = (actions + PART_ACTIONS.filter { it.section == kind })
                .filter { isValueAction(it) && it !in PER_ELEMENT_ACTIONS && it !in NO_VALUE_GROUP_ACTIONS }.distinct()
            for (action in kindValues) {
                val byValue = members.groupBy { ownActionState(state, action, it) }
                for ((value, block) in byValue) {
                    if (value == null || value == Unit || block.size < 2 || block.size >= members.size) continue
                    val keys = block.mapTo(LinkedHashSet(), ::keyOf)
                    if (keys in taken && keys !in made) continue
                    val said = action.label.replaceFirstChar { it.lowercase() } + " (" + (actionValueText(state, action, block.first()) ?: value.toString()) + ")"
                    made.getOrPut(keys) { block to mutableListOf() }.second += said
                }
            }
            taken += made.keys
        }
        return made.values.mapNotNull { (block, shares) ->
            val kind = actionKindOf(block.first())
            val actions = reached.firstOrNull { it.first == kind }?.second ?: return@mapNotNull null
            ActionGroup(kind, block, about(actions).distinct(), tag = "value", shares = shares)
        }
    }

    /**
     * User 2026-12-16: **the values that make no group of the elements sharing them** ([valueGroups]), each with why: read to
     * the second while time passes, a running countdown meets another's value for one second a minute — a group would show
     * for that second alone.
     */
    val NO_VALUE_GROUP_ACTIONS: Set<AddedAction> by lazy {
        setOf(AddedAction.TimerCountdownSeconds, AddedAction.TimerElapsed, AddedAction.TimerEnds)
    }

    /** User 2026-12-16: the value [action] holds for [row] in [state], as the groups of shared values read it ([valueGroups]). */
    fun groupValue(state: SchedulerState, action: AddedAction, row: Result): Any? = ownActionState(state, action, row)

    private fun groupedActions(sections: List<Pair<Kind?, List<AddedAction>>>, added: List<Result>, values: SchedulerState?): List<ActionGroup> {
        if (added.isEmpty()) return sections.map { (kind, actions) -> ActionGroup(kind, emptyList(), actions) }
        fun membersOf(kind: Kind?) = added.filter { kind == null || actionKindOf(it) == kind || it.kind == kind }
        // A creation row acted on as its kind ("New quota") has that kind's default configuration, nothing else of it.
        fun of(element: Result, kind: Kind?, actions: List<AddedAction>) =
            if (element.kind == Kind.Creation && kind != Kind.Creation) actions.filter { it in DEFAULT_CONFIGURATION_ACTIONS }
            // The Sleep schedule is the Sleep period's own, and no other period's.
            else actions.filter {
                (it != AddedAction.PeriodSleepSchedule || isSleepPeriod(element)) && (it != AddedAction.PeriodGuidesBlinks && it != AddedAction.PeriodEyeGoals || isEyeBreak(element)) && (it != AddedAction.TaskTreeName || belongsToTree(element)) &&
                    it !in DEFAULT_ONLY_ACTIONS
            }
        fun own(actions: List<AddedAction>) =
            actions.filterNot(::isSetAction).let { mine -> LEADING_ACTIONS.filter { it in mine } + mine.filterNot { it in LEADING_ACTIONS } }
        fun set(actions: List<AddedAction>) = actions.filter(::isSetAction)
        // The fields that write to every element of the group at once.
        fun bulk(actions: List<AddedAction>) = actions.filter { !isSetAction(it) && it !in PER_ELEMENT_ACTIONS && it !in DEFAULT_ONLY_ACTIONS }
        // The default configuration of [kind], as a group inside the group of several of its elements.
        fun defaults(kind: Kind?, actions: List<AddedAction>): List<ActionGroup> {
            // Not where the kind's creation row is added and acted on as the kind: it then has its own group.
            if (kind == null || added.any { it.kind == Kind.Creation && actionKindOf(it) == kind }) return emptyList()
            val editing = actions.filter { it in DEFAULT_CONFIGURATION_ACTIONS && !isSetAction(it) }
            if (editing.isEmpty()) return emptyList()
            val row = ItemResult(Kind.Creation, kind.name, "New " + kind.label, "")
            return listOf(ActionGroup(kind, listOf(row), editing, heading = "Default configuration of a new " + kind.label))
        }
        val general = sections.firstOrNull { it.first == null }?.second.orEmpty()
        // "Open all" and "Remove from list": the first micro group of every group of elements (user rule 2026-10-13).
        val first = general.filter { it == AddedAction.OpenEach }
        val kinds = sortedByReach(sections.filter { it.first != null }, added)
        val reached = kinds.filter { membersOf(it.first).isNotEmpty() }
        val out = ArrayList<ActionGroup>()
        val lone = added.singleOrNull()
        if (lone != null) {
            val mine = reached.map { (kind, actions) -> of(lone, kind, actions) }
            val actions = first + mine.flatMap(::own) + mine.flatMap(::set) + general
            // The default configuration of its kind is inside its group: it is the only one of it (user rule 2026-10-12).
            if (actions.isNotEmpty()) {
                out += ActionGroup(actionKindOf(lone), added, actions.distinct(), element = true, inner = reached.flatMap { defaults(it.first, it.second) })
            }
        } else {
            val whole = reached.filter { membersOf(it.first).size == added.size }
            val wide = first + general + whole.flatMap { set(it.second) } + whole.flatMap { bulk(it.second) }
            if (wide.isNotEmpty()) {
                out += ActionGroup(whole.singleOrNull()?.first, added, wide.distinct(), inner = whole.flatMap { defaults(it.first, it.second) })
            }
            for ((kind, actions) in reached) {
                val members = membersOf(kind)
                if (members.size < 2 || members.size == added.size) continue
                val about = first + set(actions) + bulk(actions)
                if (about.isNotEmpty()) out += ActionGroup(kind, members, about, inner = defaults(kind, actions))
            }
            if (values != null) out += valueGroups(reached, ::membersOf, out.mapTo(HashSet()) { g -> g.members.mapTo(HashSet(), ::keyOf) }, values) { actions ->
                first + set(actions) + bulk(actions)
            }
            for (element in added) {
                val mine = reached.filter { element in membersOf(it.first) }
                val actions =
                    first + mine.flatMap { own(of(element, it.first, it.second)) } +
                        mine.filter { membersOf(it.first).size == 1 }.flatMap { set(of(element, it.first, it.second)) }
                // …and the default configuration of a kind it is the only one of (the others have it in their group).
                val inner = mine.filter { membersOf(it.first).size == 1 }.flatMap { defaults(it.first, it.second) }
                if (actions.isNotEmpty()) out += ActionGroup(actionKindOf(element), listOf(element), actions.distinct(), element = true, inner = inner)
            }
        }
        kinds.filter { membersOf(it.first).isEmpty() }.forEach { (kind, actions) -> out += ActionGroup(kind, emptyList(), actions) }
        return out
    }

    /**
     * The actions no longer LISTED (user rule 2026-10-11: *"remove the 'Drag on the calendar'"* — the drag is a button
     * of "Blocks on the calendar" now, over the blocks checked there). Kept in the enum: an item of the lateral menu
     * made from one before is named by it, and still draws its editor. "Remove every element from the list" went the
     * same way (user rule 2026-10-13): its button stands beside "Open all", in the first micro group of every group.
     */
    /**
     * User 2026-12-09: **the actions that are a row of another one** — "Ends", a row of a timer's "Run" ([RunPart]): never
     * listed on their own, read and given by that row's pairs.
     */
    val PART_ACTIONS: Set<AddedAction> = setOf(
        AddedAction.TimerEnds, AddedAction.TimerElapsed,
        AddedAction.TimerCountdownHours, AddedAction.TimerCountdownMinutes, AddedAction.TimerCountdownSeconds,
    )

    val RETIRED_ACTIONS: Set<AddedAction> =
        setOf(
            AddedAction.DragOnCalendar, AddedAction.ClearList, AddedAction.ElementAddParent, AddedAction.ElementRemoveParent,
            // User rule 2026-11-21: the calendar's view is its right-click menu's (`CalendarUi`'s CALENDAR_MENU_VIEW_PARTS).
            AddedAction.CalendarDay, AddedAction.CalendarDisplay, AddedAction.CalendarLocks,
            // An md element's "associations" list, which every element has now ([AddedAction.ElementAssociations]).
            AddedAction.MdAssociated,
        )

    /** The general actions about the calendar: listed for the elements that can be on it ([CALENDAR_ADD_KINDS]). */
    val CALENDAR_ACTIONS: Set<AddedAction> =
        setOf(AddedAction.PlaceOnCalendar, AddedAction.CalendarBlocks, AddedAction.DragOnCalendar) + BLOCK_EDIT_ACTIONS

    /** User rule 2026-11-25: the rows over the checked blocks, after the list that checks them ([BLOCK_ACTIONS]). */
    val BLOCK_EDIT_ACTIONS: List<AddedAction>
        get() = listOf(
            AddedAction.BlockTask, AddedAction.BlockPins, AddedAction.BlockRepeat, AddedAction.BlockOpenBounds,
            AddedAction.BlockReminderTag, AddedAction.BlockCategories,
        )

    /**
     * Whose blocks the "Drag on the calendar" action holds — the added elements that can be on the calendar, by what
     * a block of each is known by there: a task's id, a period's kind, a reminder's id, an alarm's or a timer's id.
     */
    data class CalendarDragTargets(
        val taskIds: Set<TaskId> = emptySet(),
        val periodKinds: Set<String> = emptySet(),
        val reminderIds: Set<String> = emptySet(),
        val ringIds: Set<String> = emptySet(),
    ) {
        val isEmpty: Boolean get() = taskIds.isEmpty() && periodKinds.isEmpty() && reminderIds.isEmpty() && ringIds.isEmpty()
    }

    /** The [CalendarDragTargets] of the [added] elements: the tasks, periods, reminders, alarms and timers among them. */
    fun calendarDragTargets(state: SchedulerState, added: List<Result>): CalendarDragTargets {
        fun ids(kind: Kind) = added.filterIsInstance<ItemResult>().filter { it.kind == kind }.mapTo(LinkedHashSet()) { it.id }
        return CalendarDragTargets(
            taskIds = addedTaskIds(state, added).toSet(),
            periodKinds = ids(Kind.RestrictivePeriod),
            reminderIds = ids(Kind.Reminder),
            ringIds = ids(Kind.Alarm) + ids(Kind.Timer),
        )
    }

    /**
     * The instant the "Drag on the calendar" action picks the blocks at until the user says otherwise: the right-click
     * the window was opened from (the calendar's "edit…" and "add…"), else the calendar filter's instant.
     */
    fun calendarDragDefaultAt(config: Config): Long? =
        config.calendarClickMillis ?: config.filters.calendarAtMillis ?: config.filters.calendarAddAtMillis

    /** The id a default configuration wears among the added elements of its kind: no element's own. */
    const val DEFAULT_CONFIGURATION_ID: String = "(default configuration)"

    private fun audioOf(state: SchedulerState, row: Result): AudioElement? =
        (row as? ItemResult)?.takeIf { it.kind == Kind.Audio }?.let { r -> state.audios.firstOrNull { it.id == r.id } }

    private fun playlistOf(state: SchedulerState, row: Result): PlaylistElement? =
        (row as? ItemResult)?.takeIf { it.kind == Kind.Playlist }?.let { r -> state.playlists.firstOrNull { it.id == r.id } }

    /** The kinds whose added elements share ONE title field ([AddedAction.AlarmTitle]…), by that action. */
    val TITLED_KINDS: Map<AddedAction, Kind> by lazy {
        mapOf(
            AddedAction.AlarmTitle to Kind.Alarm,
            AddedAction.TimerTitle to Kind.Timer,
            AddedAction.ChronoTitle to Kind.Chrono,
            AddedAction.WorkplaceTitle to Kind.WorkplaceSetup,
            AddedAction.AudioTitle to Kind.Audio,
            AddedAction.PlaylistTitle to Kind.Playlist,
            AddedAction.QuotaTitle to Kind.Quota,
            AddedAction.ReminderTitle to Kind.Reminder,
        )
    }

    /**
     * The stored title of every added element of [kind] the account still holds, by the row's id — what the group's
     * title field reads ([sharedTitle]) and what Escape puts back ([AddedCommand.Titles]). The STORED one: a nameless
     * alarm's is blank, not the "Alarm" its row shows.
     */
    fun addedTitles(state: SchedulerState, added: List<Result>, kind: Kind): Map<String, String> {
        val ids = addedIds(added, kind).toSet()
        val all: List<Pair<String, String>> =
            when (kind) {
                Kind.Alarm -> state.alarms.map { it.id to it.label }
                Kind.Timer -> state.timers.map { it.id to it.label }
                Kind.Chrono -> state.chronos.map { it.id to it.label }
                Kind.WorkplaceSetup -> state.workplaceSetups.map { it.id to it.title }
                Kind.Audio -> state.audios.map { it.id to it.title }
                Kind.Playlist -> state.playlists.map { it.id to it.title }
                Kind.Quota -> state.quotas.map { it.id to it.title }
                Kind.Reminder -> state.chores.map { it.id.ifEmpty { it.title } to it.title }
                else -> emptyList()
            }
        val own = all.filter { it.first in ids }.toMap()
        // An added "New quota" creation row: the DEFAULT configuration's title is one of the titles the field edits
        // (anomaly 2026-10-03: with only that row added the title field had nothing to edit, and was disabled).
        return if (kind == Kind.Quota && defaultConfigurationAdded(added, Kind.Quota)) {
            mapOf(DEFAULT_CONFIGURATION_ID to state.newQuotaDefaults.title) + own
        } else {
            own
        }
    }

    /**
     * [addedAlarms], and first the account's default configuration of a new alarm (wearing [DEFAULT_CONFIGURATION_ID])
     * where the "New alarm" row is among [added] — the timers' rule ([addedTimersOrDefault]).
     */
    fun addedAlarmsOrDefault(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.AlarmEntry> {
        val own = addedAlarms(state, added)
        return if (defaultConfigurationAdded(added, Kind.Alarm)) listOf(state.newAlarmDefaults.copy(id = DEFAULT_CONFIGURATION_ID)) + own else own
    }

    /** [addedReminders], and first the default configuration of a new reminder where the "New reminder" row is added. */
    fun addedRemindersOrDefault(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.ChoreEntry> {
        val own = addedReminders(state, added)
        return if (defaultConfigurationAdded(added, Kind.Reminder)) listOf(state.newReminderDefaults.copy(id = DEFAULT_CONFIGURATION_ID)) + own else own
    }

    /** The added alarms the account still holds, in the list's order — what the alarm group's shared fields read. */
    fun addedAlarms(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.AlarmEntry> {
        val byId = state.alarms.associateBy { it.id }
        return addedIds(added, Kind.Alarm).mapNotNull { byId[it] }
    }

    /** The reminders list set to [next] ([SchedulerIntent.SetChores], anchored on today), or nothing when unchanged. */
    private fun remindersIntent(
        state: SchedulerState,
        next: List<org.example.project.scheduler.model.ChoreEntry>,
        nowMillis: Long,
        timeZone: TimeZone,
    ): List<SchedulerIntent> {
        if (next == state.chores) return emptyList()
        val todayStart = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
            .atStartOfDayIn(timeZone).toEpochMilliseconds()
        return listOf(SchedulerIntent.SetChores(next, todayStart, nowMillis))
    }

    /**
     * What the timers' SETTINGS actions edit: the added timers — led by the **default configuration** of a new timer
     * (wearing [DEFAULT_CONFIGURATION_ID]) where the "New timer" row is among [added], which is what the group of the
     * default configuration hands them ([actionGroups]). Never the run's actions: a default has none.
     */
    fun addedTimersOrDefault(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.TimerEntry> {
        val own = addedTimers(state, added)
        return if (defaultConfigurationAdded(added, Kind.Timer)) listOf(state.newTimerDefaults.copy(id = DEFAULT_CONFIGURATION_ID)) + own else own
    }

    /** [addedWorkplaceSetups], and first the default configuration of a new one where the "New workplace setup" row is added. */
    fun addedWorkplaceSetupsOrDefault(state: SchedulerState, added: List<Result>): List<WorkplaceSetup> {
        val own = addedWorkplaceSetups(state, added)
        return if (defaultConfigurationAdded(added, Kind.WorkplaceSetup)) listOf(state.newWorkplaceDefaults.copy(id = DEFAULT_CONFIGURATION_ID)) + own else own
    }

    /** [change] on the setups [ids]: the default configuration, among them, being its own setting, not a row of the list. */
    fun workplaceEdits(state: SchedulerState, ids: Set<String>, editKey: String? = null, change: (WorkplaceSetup) -> WorkplaceSetup): List<SchedulerIntent> {
        val next = state.workplaceSetups.map { if (it.id in ids) change(it) else it }
        return listOfNotNull(
            SchedulerIntent.SetNewWorkplaceDefaults(change(state.newWorkplaceDefaults)).takeIf { DEFAULT_CONFIGURATION_ID in ids },
            SchedulerIntent.SetWorkplaceSetups(next, editKey).takeIf { next != state.workplaceSetups },
        )
    }

    /** The added workplace setups the account still holds, in the list's order. */
    fun addedWorkplaceSetups(state: SchedulerState, added: List<Result>): List<WorkplaceSetup> {
        val byId = state.workplaceSetups.associateBy { it.id }
        return addedIds(added, Kind.WorkplaceSetup).mapNotNull { byId[it] }
    }

    /** The added chronos the account still holds, in the list's order. */
    fun addedChronos(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.ChronoEntry> {
        val byId = state.chronos.associateBy { it.id }
        return addedIds(added, Kind.Chrono).mapNotNull { byId[it] }
    }

    /** The added timers the account still holds, in the list's order. */
    fun addedTimers(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.TimerEntry> {
        val byId = state.timers.associateBy { it.id }
        return addedIds(added, Kind.Timer).mapNotNull { byId[it] }
    }

    /** The added reminders the account still holds, in the list's order (a row's id: the reminder's, else its title). */
    fun addedReminders(state: SchedulerState, added: List<Result>): List<org.example.project.scheduler.model.ChoreEntry> {
        val byId = state.chores.associateBy { it.id.ifEmpty { it.title } }
        return addedIds(added, Kind.Reminder).mapNotNull { byId[it] }
    }

    /** What a reminder's "Every" field reads: the formula it was typed as, else its cadence in its own unit. */
    fun reminderEveryText(chore: org.example.project.scheduler.model.ChoreEntry): String =
        chore.daysFormula.ifBlank {
            val n = chore.recurrenceUnit.fromDays(chore.spanDays)
            if (n == n.toLong().toDouble()) n.toLong().toString() else n.toString()
        }

    /** [chore] recurring every [text] (a number or a formula) of [unit] — the reminder editor's own arithmetic. */
    fun withReminderEvery(chore: org.example.project.scheduler.model.ChoreEntry, text: String, unit: org.example.project.scheduler.model.ChoreRecurrenceUnit): org.example.project.scheduler.model.ChoreEntry =
        chore.copy(
            daysFormula = text,
            recurrenceUnit = unit,
            spanDays = unit.toDays(SchedulerDomain.evaluateDayFormula(text) ?: 0.0),
        )

    /** The value every one of [items] has for [read], or null when they differ (or there is none): a shared field's. */
    fun <T, V : Any> sharedValue(items: List<T>, read: (T) -> V): V? = items.map(read).distinct().singleOrNull()

    /**
     * The alert the alarm group's one editor shows for [alerts]: a channel is on only when it is on for EVERY one
     * (so a press says "all of them"), the tone the shared one, else the first's.
     */
    fun sharedAlert(alerts: List<org.example.project.scheduler.model.AlertSettings>): org.example.project.scheduler.model.AlertSettings? {
        val first = alerts.firstOrNull() ?: return null
        return first.copy(
            sound = alerts.all { it.sound },
            voice = alerts.all { it.voice },
            notification = alerts.all { it.notification },
            vibrate = alerts.all { it.vibrate },
        )
    }

    /**
     * [alert] with only what the editor CHANGED between [shown] and [edited] — the channels and the tone nobody
     * touched stay each alarm's own.
     */
    fun withAlertChange(
        alert: org.example.project.scheduler.model.AlertSettings,
        shown: org.example.project.scheduler.model.AlertSettings,
        edited: org.example.project.scheduler.model.AlertSettings,
    ): org.example.project.scheduler.model.AlertSettings =
        alert.copy(
            sound = if (edited.sound != shown.sound) edited.sound else alert.sound,
            tone = if (edited.tone != shown.tone) edited.tone else alert.tone,
            voice = if (edited.voice != shown.voice) edited.voice else alert.voice,
            notification = if (edited.notification != shown.notification) edited.notification else alert.notification,
            vibrate = if (edited.vibrate != shown.vibrate) edited.vibrate else alert.vibrate,
        )

    /**
     * The days chips of the alarm group: a day lit in [shown] (on for every alarm) and no longer in [edited] leaves
     * every alarm, one newly in [edited] joins every alarm — never leaving an alarm with no day to ring on.
     */
    fun withDaysChange(days: Set<kotlinx.datetime.DayOfWeek>, shown: Set<kotlinx.datetime.DayOfWeek>, edited: Set<kotlinx.datetime.DayOfWeek>): Set<kotlinx.datetime.DayOfWeek> =
        (days + (edited - shown) - (shown - edited)).ifEmpty { days }

    /** What the title field shows: the one title every element of [titles] has, else empty. */
    fun sharedTitle(titles: Map<String, String>): String = titles.values.distinct().singleOrNull().orEmpty()

    /** A timer's or a chrono's run-state step, as its own row's buttons take it. */
    enum class RunStep(val label: String) { Start("start"), Pause("pause"), Reset("reset") }

    /** One action on the added elements, with its value: what [addedIntents] turns into the app's own intents. */
    sealed interface AddedCommand {
        /**
         * User 2026-12-16: intents read off the state they are applied to — a value given to another level of a default
         * configuration ([DefaultLevels]) keeps that level's other fields, never the source level's.
         */
        class OnState(val intents: (SchedulerState) -> List<SchedulerIntent>) : AddedCommand
        /** [carried] given or taken off every added task — and, with [underToo], every task under each of them. */
        data class Category(val categoryId: CategoryId, val carried: Boolean, val underToo: Boolean = false) : AddedCommand

        /**
         * User 2026-12-09 (walked: *"Create a category A, give it to task T…"*): a task's "Add a category" made none, so a
         * new user typing "A" there found no row. A category named [title] given to every added task ([underToo]: and
         * every task under each) — made first where the account has none of that name.
         */
        data class NewTaskCategory(val title: String, val underToo: Boolean = false) : AddedCommand

        /** User rule 2026-11-02: the element [parent] made a parent of every added element ([on]), or no longer one. */
        data class ElementParent(val parent: String, val on: Boolean) : AddedCommand

        /**
         * User 2026-12-01 (walked: *"Create a category 'pizza', associate it to every context that matches…"*): a category
         * named [title] given to every added element - made first where the account has none of that name.
         */
        data class NewCategory(val title: String) : AddedCommand

        /**
         * Anomaly 2026-11-19 (*"in 'add a parent', there must be the creation task element in the first place"*): a new task
         * titled [title] (a unique "New task" when blank), made a parent of every added element it may be one of.
         */
        data class NewParentTask(val title: String) : AddedCommand

        data class MinimumTime(val minutes: Int) : AddedCommand

        data class AlarmsOn(val on: Boolean) : AddedCommand

        /**
         * The titles of elements of [kind], by id — every added one given what is typed, or each given back the title
         * it had (Escape). [editKey] names the field's typing session, so its keystrokes are one History Unit.
         */
        data class Titles(val kind: Kind, val titles: Map<String, String>, val editKey: String? = null) : AddedCommand

        /**
         * [change] applied to every added alarm, as ONE list edit ([SchedulerIntent.SetAlarms]) — a shared field's
         * write: the time, a weekday, the ring's length, the repeat, a channel of the alert. [editKey] names a text
         * field's typing session (one History Unit); null for a switch or a chip.
         */
        class AlarmsEdit(
            val editKey: String? = null,
            val change: (org.example.project.scheduler.model.AlarmEntry) -> org.example.project.scheduler.model.AlarmEntry,
        ) : AddedCommand

        /**
         * Every added element of [kind] deleted from the account — its window's bin, over all of them: one list edit
         * for the alarms, timers, chronos and reminders, [SchedulerIntent.DeleteCategory] per category.
         */
        data class Delete(val kind: Kind) : AddedCommand

        /** [AlarmsEdit] for the added timers ([SchedulerIntent.SetTimers]). */
        class TimersEdit(val editKey: String? = null, val change: (org.example.project.scheduler.model.TimerEntry) -> org.example.project.scheduler.model.TimerEntry) : AddedCommand

        /** [AlarmsEdit] for the added reminders ([SchedulerIntent.SetChores]). */
        class RemindersEdit(val change: (org.example.project.scheduler.model.ChoreEntry) -> org.example.project.scheduler.model.ChoreEntry) : AddedCommand

        /** Every added alarm's time of day set to the clock's, to the minute — its days, and an isolated ring's date, kept. */
        data object AlarmsTimeNow : AddedCommand

        /** Every added reminder's time in the day set to the clock's, to the minute. */
        data object RemindersTimeNow : AddedCommand

        data class TimersRun(val step: RunStep) : AddedCommand

        data class ChronosRun(val step: RunStep) : AddedCommand

        /** The task edit window's resilience over the added schedulable leaves ([SchedulerIntent.SetPeriodResilience]). */
        data class Resilience(val kind: String, val value: Double) : AddedCommand

        data class ScheduleUnit(val entries: List<org.example.project.scheduler.model.ScheduleUnitEntry>) : AddedCommand

        /** User rule 2026-11-19: a new md element of [text], associated with every added element ([MdDomain]). */
        data class MdAdd(val text: String = "") : AddedCommand

        /** User rule 2026-11-19: md element [id]'s text, [editKey] coalescing what is typed into one field. */
        data class MdSetText(val id: String, val text: String, val editKey: String? = null) : AddedCommand

        /** User rule 2026-11-19: md element [id] no longer associated with the added elements, on either side. */
        data class MdDissociate(val id: String) : AddedCommand

        /** User rule 2026-11-16: one place's weight as a formula of the instant (blank: the constant). */
        data class WeightFormula(val cellId: CellId, val formula: String) : AddedCommand

        /** User rule 2026-11-16: every added task's minimum length as a formula of the instant (blank: the constant). */
        data class MinimumFormula(val formula: String) : AddedCommand

        /** User rule 2026-11-13: the name of every tree the added tasks belong to. */
        data class TreeName(val name: String) : AddedCommand

        /** Null = the top level. */
        data class AddUnder(val parentTaskId: TaskId?) : AddedCommand

        data object CollapseSubtrees : AddedCommand

        data object AddDefaultSubtree : AddedCommand

        /** The drawing of every added period ([SchedulerIntent.SetPeriodDrawing]). */
        data class Drawing(val drawing: PeriodDrawing) : AddedCommand

        /** The task edit window's ✕ on one of a task's places ([SchedulerIntent.RemoveTaskPath]). */
        data class RemovePath(val cellId: CellId) : AddedCommand

        /**
         * An intent an element's own editor writes as it is (a category's rules, a period's combinations) — the removed
         * edit window's write, which needs no translation; routed here so the actions keep one write path.
         */
        data class Raw(val intent: SchedulerIntent) : AddedCommand

        /** Every added period of the account's own deleted ([SchedulerIntent.RemovePeriodKind]); a default one stays. */
        data object DeletePeriods : AddedCommand

        /** Every added DEFAULT period back to how the app ships it ([SchedulerIntent.ResetPeriodKinds]). */
        data object ResetDefaultPeriods : AddedCommand
    }

    /**
     * The kinds of period a list shows: those offered ([SchedulerState.offeredPeriodKinds]), and one of the former kinds only as long as
     * the calendar holds a period of it the user can edit or remove.
     */
    fun listedPeriodKinds(state: SchedulerState): List<String> {
        val stored = state.panels.filter { SchedulerDomain.isUserPlaced(it) && !SchedulerDomain.isDerivedInactivityFill(it) }.mapTo(HashSet()) { it.restrictiveKind }
        return state.allPeriodKinds.filter { it !in PeriodKinds.FORMER_KINDS || it in stored }
    }

    /** The periods among [added] the account still holds, each once, in the list's order. */
    fun addedPeriodKinds(state: SchedulerState, added: List<Result>): List<String> =
        added.filterIsInstance<ItemResult>()
            .filter { it.kind == Kind.RestrictivePeriod && it.id in state.allPeriodKinds }
            .map { it.id }
            .distinct()

    // ----- The calendar filter (user rule 2026-10-01) ----------------------------------------------------

    /**
     * User rule 2026-10-07: the three states of the calendar filter of the Search window the calendar's "add…" opens —
     * *"what can be added without removing anything where the user right-clicked, what can be added, or no filter"*.
     */
    enum class CalendarAddFilter(val label: String) {
        KeepingEverything("Can be added without removing anything"),
        Addable("Can be added"),
        None("No filter"),
    }

    /**
     * [state] cut down to what laying something over `[atMillis, endMillis)` can touch — the panels within a day of
     * the span, no history, no re-plan — so [calendarAddKeepsEverything] can be asked of every row of a list.
     */
    fun calendarAddSurroundings(state: SchedulerState, atMillis: Long, endMillis: Long): SchedulerState {
        val day = 24L * 60L * 60L * 1000L
        return state.copy(
            panels = state.panels.filter { it.endEpochMillis > atMillis - day && it.startEpochMillis < endMillis + day },
            histories = org.example.project.scheduler.state.SchedulerHistories(),
            automaticSchedule = false,
        )
    }

    /**
     * User rule 2026-10-07: **whether adding [result] to the calendar over `[atMillis, endMillis)` removes nothing** —
     * every panel there (a task's, a period's, whoever laid it) still stands over all it stood over, and no recorded
     * work is gone. Asked of the ADD ITSELF: the drafts "Add to the calendar" lays ([calendarDrafts]) are put through
     * the reducer that lays them, on [around] ([calendarAddSurroundings]), and what was there is looked for in what
     * is left — never a second reading of what a period refuses or what gives way to what. A row that lays no panel
     * (an alarm's ring, a timer, a "creation" row) removes nothing.
     */
    fun calendarAddKeepsEverything(
        around: SchedulerState,
        result: Result,
        atMillis: Long,
        endMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        val drafts =
            calendarDrafts(around, listOf(result), atMillis, timeZone, endMillis)
                .filter { it.kind != CalendarElements.Kind.Alarm }
                .map { draft ->
                    // Seeded as the element window seeds a task's panel: the task's own answer to "no screen".
                    if (draft.kind != CalendarElements.Kind.TaskPanel) draft
                    else draft.copy(noScreenResilience = draft.taskId?.let { around.tasks[it]?.resilienceFor(PeriodKinds.NO_SCREEN) } ?: 0.0)
                }
        if (drafts.isEmpty()) return true
        val after =
            org.example.project.scheduler.state.SchedulerReducer.reduce(
                around, org.example.project.scheduler.state.SchedulerIntent.AddCalendarElements(drafts),
            )
        val panelsKept =
            around.panels.all { was ->
                after.panels.any {
                    it.taskId == was.taskId && it.restrictiveKind == was.restrictiveKind && it.chore == was.chore &&
                        it.startEpochMillis <= was.startEpochMillis && it.endEpochMillis >= was.endEpochMillis
                }
            }
        return panelsKept && around.tasks.all { (id, task) -> after.tasks[id]?.record == task.record }
    }

    /**
     * The kinds of what the calendar's "add…" can lay — what its Search window lists. Not "creation": its rows make an
     * element NOW, not at the right-click (the filter still keeps them when the user checks that kind).
     */
    val CALENDAR_ADD_KINDS: Set<Kind> = setOf(Kind.Task, Kind.RestrictivePeriod, Kind.Reminder, Kind.Alarm, Kind.Timer)

    /**
     * Whether [row] is a "creation" row "Add to the calendar" lays a NEW element for ([calendarDrafts]): "New task" (user
     * 2026-12-05) and "New alarm". The others are made by their own window first.
     */
    fun calendarLaysCreation(row: Result): Boolean =
        row is ItemResult && row.kind == Kind.Creation && (row.id == Kind.Task.name || row.id == Kind.Alarm.name)

    /** The kinds a "creation" row the calendar filter keeps can be: the ones the calendar lays a new one of. */
    private val CALENDAR_CREATABLE: Set<Kind> = setOf(Kind.Task, Kind.RestrictivePeriod, Kind.Alarm, Kind.Reminder)

    /**
     * The Search window the calendar's "add…" opens at [atMillis] (user rule 2026-10-01): what can be added there,
     * the filter on that instant, and the right-click remembered for the filter's button.
     */
    fun calendarAddConfig(atMillis: Long): Config =
        contextDefault(CALENDAR_ADD_CONTEXT).let {
            it.copy(filters = it.filters.copy(calendarAddAtMillis = atMillis), calendarClickMillis = atMillis)
        }

    /**
     * User rule 2026-12-01: **a list of elements laid out as a tree to navigate** ([Config.navigationTree], while no bar
     * holds text): what is at its root ([roots]) and what each type node holds ([rowsOf], by [nodeKeyOf]). A row [rowsOf] says
     * nothing of has its element's own children.
     */
    data class NavigationTree(val roots: List<Result>, val rowsOf: Map<String, List<Result>>)

    /** The node of a tree to navigate holding the tasks no tree reaches ([navigationTreeOf]). */
    const val OUT_OF_TREE_TASKS: String = "Tasks taken out of every tree"

    /** Its id and key ([keyOf]): under the "Tasks" node, beside the global root. */
    const val OUT_OF_TREE_ID: String = "Task/out of every tree"
    val OUT_OF_TREE_KEY: String = Kind.Type.name + "/" + OUT_OF_TREE_ID

    /** The key of the type node holding the rows of [kind] ([Kind.Type]). */
    fun typeNodeKey(kind: Kind): String = Kind.Type.name + "/" + kind.name

    /**
     * User rule 2026-12-01 (*"Add anything in the timeline … The global root, then a parent for the periods etc…?"*):
     * **[rows] — what the list's configuration keeps, in its order — as a tree a new user walks without knowing where to
     * look.** One root row per type, in the types' order, a node named by its plural ("Restrictive periods") holding that
     * type's creation row first, then its rows — the tasks' ("Tasks", user 2026-12-05) holding the global root first ("Task
     * trees", its sub-tree the live tree, where the user's own grouping is), then "New task". A type with no row but its creation row keeps that
     * row at the root: a node of one row is a click for nothing. Null — the list stays flat — when that would leave one
     * root row or fewer (one type: the tree adds a click and says nothing). Tasks the global root does not reach — taken
     * out of every tree, still in the account and still laid by hand (user rule 2026-12-01) — stand under a node of their
     * own inside "Tasks", [OUT_OF_TREE_TASKS].
     */
    fun navigationTreeOf(state: SchedulerState, rows: List<Result>): NavigationTree? {
        val creationOf = rows.filterIsInstance<ItemResult>().filter { it.kind == Kind.Creation }.associateBy { it.id }
        val byKind = rows.filter { it.kind != Kind.Creation && it.kind != Kind.Type }.groupBy { it.kind }
        val kinds = Kind.entries.filter { it in byKind || it.name in creationOf }
        if (kinds.size < 2) return null
        val roots = ArrayList<Result>()
        val rowsOf = LinkedHashMap<String, List<Result>>()
        for (kind in kinds) {
            val creation = creationOf[kind.name]
            val own = byKind[kind].orEmpty()
            when {
                own.isEmpty() -> roots += creation!!
                kind == Kind.Task -> {
                    // User 2026-12-05 (*"the three first rows are task trees, new task and tasks taken out of every tree.
                    // Should they be grouped inside one row for 'tasks'?"*): one "Tasks" node, as every other type.
                    val held = ArrayList<Result>()
                    val (inTree, outOfTree) = own.partition { it is TaskResult && it.inTaskTree }
                    if (inTree.isNotEmpty()) {
                        held += resolve(state, listOf(taskKey(org.example.project.scheduler.model.WellKnownIds.ROOT_TASK)), { emptyMap() })
                            .ifEmpty { return null }
                    }
                    creation?.let { held += it }
                    // What the global root does not reach still is a row the list keeps: under a node saying why, in the
                    // words of the "In a task tree" filter's answer.
                    if (outOfTree.isNotEmpty()) {
                        held += ItemResult(Kind.Type, OUT_OF_TREE_ID, OUT_OF_TREE_TASKS, outOfTree.size.toString())
                        rowsOf[OUT_OF_TREE_KEY] = outOfTree
                    }
                    if (held.size == 1) roots += held.single()
                    else {
                        roots += ItemResult(Kind.Type, kind.name, kind.plural.replaceFirstChar { it.uppercase() }, own.size.toString())
                        rowsOf[typeNodeKey(kind)] = held
                    }
                }
                else -> {
                    roots += ItemResult(Kind.Type, kind.name, kind.plural.replaceFirstChar { it.uppercase() }, own.size.toString())
                    rowsOf[typeNodeKey(kind)] = listOfNotNull(creation) + own
                }
            }
        }
        return NavigationTree(roots, rowsOf)
    }

    /**
     * User 2026-12-22: **[rows] laid out by their categories** ([Config.categoryTree]), through the DAG the md files' lists are
     * read off ([CategoryDag]): each element once, in the node whose categories — its own and those of every node above — are
     * the element's ([ElementTree.categoriesAbove]); one with direct parents, right under each of them instead
     * ([ElementTree.directParents]). A node is its category's own row, under each node right above it, holding
     * the categories under it, then its elements in the list's order. What has no category stays at the root, after the
     * categories; a "New …" row comes first. A listed category that is a node is that node, not an element beside it.
     *
     * No other row opens on anything: a task's parents and children are replaced. [flat] (a bar holds text): no category row either.
     */
    fun categoryTreeOf(state: SchedulerState, rows: List<Result>, flat: Boolean = false, order: List<String> = emptyList()): NavigationTree {
        val creations = rows.filter { it.kind == Kind.Creation }
        var elements = rows.filter { it.kind != Kind.Creation }
        val rowsOf = HashMap<String, List<Result>>()
        elements.forEach { rowsOf[keyOf(it)] = emptyList() }
        if (flat) return NavigationTree(rows, rowsOf)
        val categoriesOf = ElementTree.categoriesAbove(state)
        // (a category is not in itself, were two put in each other)
        val carried = elements.associate { row -> keyOf(row).let { it to categoriesOf(it) - it } }
        val direct = ElementTree.directParents(state)
        val asCategory = (if (direct.isEmpty()) carried else ElementTree.ascendants(state).let { above -> carried.mapValues { above(it.key) } }).values.flatMapTo(LinkedHashSet()) { it }
        // What the DAG of the tasks has under others, all listed here ([TaskDag]): a row that holds those too.
        val subLists = ElementCategories.inCategoryTree(state)
        val stands = TaskDag.hostKeys(state, subLists).filterValues { of -> of.all(carried::containsKey) }
        stands.filterKeys { it in carried || it in asCategory }.values.flatten().forEach { asCategory += it }
        val titles = categoryTitlesOf(state, asCategory + state.categories.map { ElementTree.categoryKey(it.id) })
        val used = carried.filterKeys { it !in titles }.values.flatMapTo(HashSet()) { it }
        // Listed categories: the ones no other element is in are elements, the deepest saying which of the others are nodes.
        val alone = elements.map(::keyOf).filter { it in titles }.sortedByDescending { carried.getValue(it).size }
            .filterTo(HashSet()) { key -> (key !in used).also { if (it) used += carried.getValue(key) } }
        val byKey = elements.associateBy(::keyOf)
        elements = elements.filter { row -> keyOf(row).let { it !in titles || (it in alone && it !in used) } }
        val laid = elements.mapTo(LinkedHashSet(), ::keyOf)
        val hostsOf = { key: String -> stands[key].orEmpty() }
        fun laidOut() = CategoryLayout.of(byKey.keys.filter { it in laid }, categoriesOf, subLists, titles, order, CategoryDag.workFor(state.planQ()), hostsOf) { direct[it].orEmpty() }
        var layout = laidOut()
        // A listed category that is no node (what is in it stands with its sub-list, under what they share) is an element, the
        // deepest first: another may be a node once those are laid.
        while (subLists.isNotEmpty() || direct.isNotEmpty()) {
            val drawn = layout.drawn()
            val missing = byKey.keys.filter { it !in drawn }
            if (!laid.addAll(missing.filter { key -> missing.none { it != key && key in carried.getValue(it) } })) break
            layout = laidOut()
        }
        val nodes = layout.nodes
        val under = Array(nodes.size) { ArrayList<Int>() }
        nodes.forEachIndexed { i, node -> node.parents.forEach { under[it] += i } }
        // What a node holds, at any depth (two categories may each be in the other: read once each).
        val held = Array(nodes.size) { start ->
            val seen = hashSetOf(start)
            val from = arrayListOf(start)
            val out = HashSet<String>()
            while (from.isNotEmpty()) from.removeAt(from.size - 1).let { i -> out += nodes[i].elements; under[i].forEach { if (seen.add(it)) from += it } }
            out.size
        }
        val categoryRows = resolve(state, asCategory.filter { ElementTree.kindOf(it) != Kind.Category }, { emptyMap() }).associateBy(::keyOf)
        val place = byKey.keys.withIndex().associate { it.value to it.index }
        fun nameOf(i: Int): String = nodes[i].category?.let(titles::getValue)
            ?: (nodes[i].elements.sortedBy { place[it] ?: Int.MAX_VALUE }.map { byKey.getValue(it).name } + under[i].mapNotNull { nodes[it].category }.map(titles::getValue)).joinToString(", ")
        fun rowOf(i: Int, parent: Int?): Result {
            val node = nodes[i]
            val also = node.parents.filter { it != parent }.mapNotNull { nodes[it].category }.map(titles::getValue).distinct()
            val detail = held[i].toString() + if (also.isEmpty()) "" else also.joinToString(prefix = " · also in ")
            val key = node.category ?: return ItemResult(Kind.Type, node.id, nameOf(i), detail, node = node.id)
            return when (val row = byKey[key]?.takeIf { it.kind != Kind.Category } ?: categoryRows[key]) {
                is TaskResult -> row.copy(node = node.id)
                is ItemResult -> row.copy(node = node.id)
                else -> ItemResult(Kind.Category, key.substringAfter('/'), titles.getValue(key), detail, node = node.id)
            }
        }
        fun byTitle(of: List<Int>) = of.sortedBy { nameOf(it).lowercase() }
        nodes.forEachIndexed { i, node ->
            rowsOf[node.id] = byTitle(under[i]).map { rowOf(it, i) } + node.elements.sortedBy(place::getValue).map(byKey::getValue)
        }
        // What a task takes in beside what must be under it stands there too, with what is under it ([TaskDag.takenIn]).
        for ((taker, of) in TaskDag.takenIn(state)) {
            val taken = of.mapNotNull { key -> nodes.indices.firstOrNull { nodes[it].category == key }?.let { rowOf(it, null) } ?: byKey[key] }
            if (taken.isEmpty()) continue
            val at = nodes.filter { it.category == taker }.map { it.id }.ifEmpty { listOf(taker).filter(byKey::containsKey) }
            for (id in at) rowsOf[id] = rowsOf[id].orEmpty() + taken.sortedBy { it.name.lowercase() }
        }
        val top = nodes.indices.filter { nodes[it].parents.isEmpty() }
        val roots = byTitle(top).map { rowOf(it, null) }
        // A row the configuration keeps is never dropped: one no node reaches (categories in each other's sub-lists) stands at the root.
        val drawn = layout.drawn()
        val loose = layout.loose.toHashSet()
        return NavigationTree(creations + roots + byKey.filterKeys { it in loose || it !in drawn }.values, rowsOf)
    }

    /** What the elements [keys] are named as categories: a category object by its title, any other element by its row's name. */
    fun categoryTitlesOf(state: SchedulerState, keys: Collection<String>): Map<String, String> {
        val objects = state.categories.associate { ElementTree.categoryKey(it.id) to it.title }
        val others = resolve(state, keys.filter { it !in objects }.distinct(), { emptyMap() }).associate { keyOf(it) to it.name }
        return keys.mapNotNull { key -> (objects[key] ?: others[key])?.let { key to it } }.toMap()
    }

    /**
     * What the pop-up window a row's arrow opens in a window of [config] lists ([Config.expandInPopup]): the rows under it in the tree
     * the window is laid out as, where [inTree] ([node] is the row's there), else the children of [key]. Its own rows open so too.
     */
    fun expandedPopupConfig(state: SchedulerState, config: Config, key: String, node: String, inTree: Boolean, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): Config {
        if (inTree || node.startsWith(CATEGORY_NODE)) return config.copy(query = "", treeRoot = node)
        val plain = config.copy(query = "", extraQueries = emptyList(), navigationTree = false, pinned = emptyList(), added = emptyList())
        // docs/general/window_row.md § Caller: "the caller uses the current DAG to know what row to show" — in a window laid out
        // as no DAG too. An element that is nobody's category has no place in it: its own children.
        val categories = ElementTree.ascendants(state)
        val below = (ElementCategories.directIndex(state).keys + ElementTree.directParents(state).keys).filter { it != key && key in categories(it) } + TaskDag.takenIn(state, key)
        // What the graph has right under it at this place ([ElementGraph]): the pop-up says the elements above it, each once.
        val path = config.treeRoot?.takeUnless { it.startsWith(CATEGORY_NODE) }?.split(ROOT_PATH).orEmpty().filter { it != key } + key
        val right = ElementGraph.rows(state, key, path, claudeLogs = claudeLogs).map(::keyOf)
        return if (below.isNotEmpty() || right.toSet() != (ElementTree.childrenOf(state, key, claudeLogs) - path.toSet()).toSet()) plain.copy(
            treeRoot = path.joinToString(ROOT_PATH), categoryTree = true,
            kinds = (below + right).mapNotNullTo(LinkedHashSet()) { k -> ElementTree.kindOf(k)?.takeIf { it != Kind.Type } }, filters = Filters(),
        )
        else plain.copy(
            treeRoot = null, categoryTree = false,
            kinds = ElementTree.childrenOf(state, key, claudeLogs).mapNotNullTo(LinkedHashSet()) { ElementTree.kindOf(it) },
            filters = Filters(childrenOf = setOf(key)),
        )
    }

    /**
     * What a pop-up window lists of [listed] under [root] ([Config.treeRoot]): the rows of that node of [tree], or, [root] an element's
     * key after those of the elements above it ([ROOT_PATH] between them), what its arrow opens on in any window ([ElementGraph.rows]).
     * [typed]: a name typed finds any row below it, at any depth.
     */
    fun underTreeRoot(state: SchedulerState, tree: NavigationTree?, listed: List<Result>, root: String, typed: Boolean): List<Result> {
        val path = if (root.startsWith(CATEGORY_NODE)) emptyList() else root.split(ROOT_PATH)
        if (typed) {
            val of = if (path.isEmpty()) root.removePrefix(CATEGORY_NODE).substringBefore('|').split(',').filter { it.isNotEmpty() } else listOf(path.last())
            val above = ElementTree.ascendants(state)
            return listed.filter { row -> above(keyOf(row)).containsAll(of) }
        }
        if (path.isEmpty()) tree?.rowsOf?.get(root)?.takeIf { it.isNotEmpty() }?.let { return it }
        // (a category is a row of the graph, whatever kinds are listed)
        val kept = listed.mapTo(HashSet(), ::keyOf)
        return ElementGraph.rows(state, path.lastOrNull() ?: root, path).filter { keyOf(it) in kept || (it as? ItemResult)?.node != null || (it as? TaskResult)?.node != null }
    }

    /** Between the keys of [Config.treeRoot]: an element and those above it, the highest first. */
    const val ROOT_PATH: String = "\u001f"

    /** The rows of [tree], laid out of [listed], that are right under the element [root], wherever it is there; else those it is a direct category or parent of. */
    internal fun underElement(state: SchedulerState, tree: NavigationTree, listed: List<Result>, root: String): List<Result> {
        tree.rowsOf[root]?.takeIf { it.isNotEmpty() }?.let { return it }
        val nodes = (tree.roots + tree.rowsOf.values.flatten()).filter { keyOf(it) == root }.map(::nodeKeyOf).filter { it != root }.distinct()
        val under = nodes.flatMap { tree.rowsOf[it].orEmpty() }.distinctBy(::nodeKeyOf)
        if (under.isNotEmpty()) return under
        val direct = ElementCategories.directIndex(state)
        val parents = ElementTree.directParents(state)
        return listed.filter { row -> keyOf(row).let { root in direct[it].orEmpty() || root in parents[it].orEmpty() } }
    }

    /** What a node's id of the category DAG starts with ([CategoryLayout]). */
    const val CATEGORY_NODE: String = "CategoryNode/"

    /** The kinds of what can be on the calendar at an instant — what the calendar's "edit…" lists. */
    val CALENDAR_AT_KINDS: Set<Kind> = setOf(Kind.Task, Kind.RestrictivePeriod, Kind.Reminder, Kind.Alarm, Kind.Timer)

    /**
     * How far from the right-click a mark with no length (a reminder tag, an alarm's ring, a timer's end) may be and
     * still be "there": the calendar hit-tests those by the height they are DRAWN at, which no instant can say.
     */
    const val CALENDAR_MARK_TOLERANCE_MILLIS: Long = 15 * 60_000L

    /**
     * The Search window the calendar's "edit…" opens at [atMillis] (user rule 2026-10-01): what is on the timeline
     * there, the filter on that instant, and the right-click remembered for the filter's button — listed in the
     * order the hover bubble names them there ([CALENDAR_BUBBLE_SORT], user rule 2026-10-02).
     */
    fun calendarAtConfig(atMillis: Long): Config =
        contextDefault(CALENDAR_AT_CONTEXT).let {
            it.copy(filters = withBoxesAt(it.filters.copy(calendarAtMillis = atMillis), atMillis), calendarClickMillis = atMillis)
        }

    /**
     * User rule 2026-10-11: *"the fields 'Every box from' and 'Every box until' should be both set to the date and
     * time of the right-click"* — [filters] with the four of them (a task's, a period's) at [atMillis]. What the
     * calendar's "edit…" opens with, and moves an open window to.
     */
    fun withBoxesAt(filters: Filters, atMillis: Long): Filters =
        filters.copy(taskBoxesFrom = atMillis, taskBoxesUntil = atMillis, periodBoxesFrom = atMillis, periodBoxesUntil = atMillis)

    /** The four "Every box from / until" fields, as what a pick on the calendar writes ([withBoxBound]). */
    enum class BoxBound { TaskFrom, TaskUntil, PeriodFrom, PeriodUntil }

    /** [filters] with the bound [which] at [atMillis] (null: no bound on that side). */
    fun withBoxBound(filters: Filters, which: BoxBound, atMillis: Long?): Filters =
        when (which) {
            BoxBound.TaskFrom -> filters.copy(taskBoxesFrom = atMillis)
            BoxBound.TaskUntil -> filters.copy(taskBoxesUntil = atMillis)
            BoxBound.PeriodFrom -> filters.copy(periodBoxesFrom = atMillis)
            BoxBound.PeriodUntil -> filters.copy(periodBoxesUntil = atMillis)
        }

    /**
     * How far past the right-click a screen break may START and still be "there": the calendar's "edit…" names its
     * instant to the MINUTE, and a 20 s break is shorter than that — at the instant itself it was never found.
     */
    const val CALENDAR_BREAK_WINDOW_MILLIS: Long = 60_000L

    /**
     * **The screen breaks drawn on the calendar at [atMillis]** among [breaks] (each a span and the kind the break
     * is, `DynamicPeriods.breakKind`): those covering it, or starting within [CALENDAR_BREAK_WINDOW_MILLIS] after it.
     * The breaks are not in the state's panels (the line banks them locally, the look ahead predicts them), so
     * [calendarElementsAt] is handed their kinds by the calendar, with the layer bands' (anomaly 2026-10-03: "edit…"
     * on a past 20 s break listed no break).
     */
    fun calendarBreaksAt(breaks: List<Pair<TaskTimeRange, String>>, atMillis: Long): List<Pair<TaskTimeRange, String>> =
        breaks.filter { (span, _) ->
            span.endEpochMillis > atMillis && span.startEpochMillis < atMillis + CALENDAR_BREAK_WINDOW_MILLIS
        }

    /** The period kinds a break of [breakKind] is on the calendar: its own, and the elements the account's rules make it carry. */
    fun calendarBreakKinds(breakKind: String, config: PeriodKindConfig): Set<String> {
        val own = breakKind.ifBlank { PeriodKinds.INACTIVITY }
        return config.kindsOf(own).filterTo(HashSet()) { it == own || it !in PeriodKinds.FORMER_KINDS }
    }

    /** The whole list in the calendar hover bubble's order ([SortKey.CalendarBubble]). */
    val CALENDAR_BUBBLE_SORT: SortMethod = SortMethod(null, SortKey.CalendarBubble)

    /** [sorts] with [CALENDAR_BUBBLE_SORT] on and DOMINANT — what the calendar's "edit…" turns on. */
    fun withCalendarBubbleSort(sorts: List<SortMethod>): List<SortMethod> =
        listOf(CALENDAR_BUBBLE_SORT) + sorts.filterNot { it.sameMethod(CALENDAR_BUBBLE_SORT) }

    /**
     * **The keys ([keyOf]) of what is on the calendar at [atMillis]**: a task one of whose placed boxes or records
     * covers it; every kind of period covering it ([calendarKindsAt], what each carries included); a reminder with a tag,
     * an armed alarm ringing (that weekday, that time of day) and a running timer ending, within
     * [CALENDAR_MARK_TOLERANCE_MILLIS] of it.
     */
    fun calendarElementsAt(
        state: SchedulerState,
        atMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        /** What the devices put there ("screen on", "computer", "phone"), and the breaks: see [results]. */
        layerKindsAt: (Long) -> Set<String> = { emptySet() },
    ): Set<String> {
        val out = HashSet<String>()
        fun covers(start: Long, end: Long) = start <= atMillis && atMillis < end
        fun near(instant: Long) = kotlin.math.abs(instant - atMillis) <= CALENDAR_MARK_TOLERANCE_MILLIS
        // Anomaly 2026-10-11 (*"I right-clicked on the 15min break right after now line … but the result list has a
        // task"*): a task is NOT on the calendar where a screen break drawn there refuses it. Its stored run spans
        // the break — the rules hold it at the line across a break the line carries, and a panel placed by hand runs
        // through one — and the calendar draws it cut ([SchedulerDomain.atLine], the column's break holes); so must
        // this. Asked of the breaks the calendar DRAWS over the instant ([drawnPeriodKindsAt]).
        val breaksHere = drawnPeriodKindsAt(atMillis).orEmpty().filter { it in PeriodKinds.BREAK_KINDS }
        fun underBreak(taskId: TaskId) = breaksHere.any { SchedulerDomain.periodRefuses(state.tasks, taskId, it, state.periodKindConfig) }
        for (panel in SchedulerDomain.statedPanels(state)) {
            if (panel.chore) {
                if (near(panel.startEpochMillis)) {
                    SchedulerDomain.reminderIdOfChorePanel(panel.id)?.let { out += Kind.Reminder.name + "/" + it }
                }
                continue
            }
            if (covers(panel.startEpochMillis, panel.endEpochMillis)) panel.taskId?.takeIf { !underBreak(it) }?.let { out += taskKey(it) }
        }
        for (task in state.tasks.values) {
            if (!underBreak(task.id) && task.record.any { covers(it.startEpochMillis, it.endEpochMillis) }) out += taskKey(task.id)
        }
        // (one of the former kinds only where a period of it stands: what the rules bring for the plan's sake is no element)
        val standing = SchedulerDomain.statedPanels(state).filter { covers(it.startEpochMillis, it.endEpochMillis) }.mapTo(HashSet()) { it.restrictiveKind }
        (calendarKindsAt(state, atMillis).filter { it !in PeriodKinds.FORMER_KINDS || it in standing } + layerKindsAt(atMillis))
            .forEach { out += Kind.RestrictivePeriod.name + "/" + it }
        val local = Instant.fromEpochMilliseconds(atMillis).toLocalDateTime(timeZone)
        val minuteOfDay = local.hour * 60 + local.minute
        val toleranceMinutes = (CALENDAR_MARK_TOLERANCE_MILLIS / 60_000L).toInt()
        for (alarm in state.alarms) {
            if (!alarm.enabled || ((alarm.isolated || alarm.days.isNotEmpty()) && !alarm.ringsOn(local.date))) continue
            val distance = kotlin.math.abs(alarm.timeOfDayMinutes - minuteOfDay).let { minOf(it, 24 * 60 - it) }
            if (distance <= toleranceMinutes) out += Kind.Alarm.name + "/" + alarm.id
        }
        for (timer in state.timers) {
            if (timer.endsAtMillis?.let(::near) == true) out += Kind.Timer.name + "/" + timer.id
        }
        return out
    }

    /**
     * Every kind of restrictive period covering [atMillis] on the calendar, with what each carries
     * ([PeriodKindConfig.kindsOf]) — the environment a task laid there would stand in. Read off the panels, the
     * dynamic periods included: a task cannot be put inside a 20 s break that accepts nobody.
     */
    fun calendarKindsAt(state: SchedulerState, atMillis: Long): Set<String> {
        val config = state.periodKindConfig
        // As the calendar draws them where it shows the instant: a period that gave way to a line at a screen is not
        // there (anomaly 2026-10-07 — at 03:14, at the screen inside the schedule's Sleep window, the stored window
        // still covered the whole night and no task could be "added": the list held the creation row alone).
        val drawn = drawnPeriodKindsAt(atMillis)
        val kinds =
            drawn ?: SchedulerDomain.statedPanels(state)
                .filter { it.startEpochMillis <= atMillis && atMillis < it.endEpochMillis }
                .mapNotNull { it.restrictiveKind.takeIf(String::isNotEmpty) }
        return kinds.flatMapTo(HashSet()) { config.kindsOf(it) }
    }

    /**
     * **The kinds of the periods the calendar DRAWS at an instant**, or null where it shows nothing of it — injected by
     * `App`, which derives them. The stored panels cannot say it alone: a Sleep window the schedule lays is stored
     * over its whole night, and is cut where somebody was at a screen in it
     * from what the devices observed, which is not in the state. None where nothing draws a calendar (a
     * test, a headless engine): the stored panels are then the answer.
     */
    var drawnPeriodKindsAt: (Long) -> Set<String>? = { null }

    /**
     * Whether [result] can be added to the calendar at [atMillis] — what the calendar can show there: a task the
     * scheduler may place (a leaf in the tree), WHATEVER PERIOD STANDS THERE (anomaly 2026-10-07: "add…" on a Sleep
     * period listed no task under "Can be added" — the user: *"all the schedulable tasks … must appear in the result
     * list. If the filter was 'can be added without removing anything', then the result list would only show the task
     * creation element, since the current configurations don't allow any task during a sleep period"*; what the
     * periods there refuse is the stricter state's question, [calendarTaskStandsIn]); any kind of restrictive period; a reminder (a tag of it); an
     * alarm (user rule 2026-10-01: it then rings at that time of day, on that weekday too — [calendarDrafts]); a timer
     * the instant is still ahead of and within its longest run (it then ends there — [calendarTimerIntents]); and the
     * "creation" rows of the kinds the calendar lays a new one of. Nothing else is.
     */
    fun calendarAddable(state: SchedulerState, result: Result, atMillis: Long, nowMillis: Long): Boolean =
        when (result) {
            // User rule 2026-12-01: a task taken out of every tree is still laid by hand ([SchedulerDomain.isAddableTask]).
            is TaskResult -> state.tasks[result.taskId] != null && SchedulerDomain.isAddableTask(state, result.taskId)
            is ItemResult -> when (result.kind) {
                Kind.RestrictivePeriod -> result.id in state.allPeriodKinds
                Kind.Reminder -> true
                Kind.Alarm -> state.alarms.any { it.id == result.id }
                Kind.Timer -> state.timers.any { it.id == result.id } && timerCanEndAt(atMillis, nowMillis)
                Kind.Creation -> Kind.entries.firstOrNull { it.name == result.id } in CALENDAR_CREATABLE
                else -> false
            }
        }

    /**
     * **"Without removing anything"**, for a task: whether its resilience lets it run in the periods [kindsAt] standing
     * where it would be added (their product above 0, [PeriodKinds.multiplier]). One that cannot could only stand
     * there with the period gone — and the periods the calendar derives (the schedule's Sleep window, a break) are in
     * no panel the add's reducer could be seen to remove. Every other row passes.
     */
    fun calendarTaskStandsIn(state: SchedulerState, result: Result, kindsAt: Set<String>): Boolean =
        result !is TaskResult || state.tasks[result.taskId]?.let { PeriodKinds.multiplier(it.resilience, kindsAt, it.id) > 0.0 } != false

    /** Whether a timer started now can end at [atMillis]: ahead of the clock, and no further than its longest run. */
    private fun timerCanEndAt(atMillis: Long, nowMillis: Long): Boolean =
        atMillis > nowMillis && atMillis - nowMillis <= org.example.project.scheduler.model.TimerEntry.MAX_TIMER_SECONDS * 1_000L

    /**
     * "Add to the calendar" for the added TIMERS: each one put on the clock so that it ends at [atMillis] — reset, its
     * time left `atMillis − now`, started ([TimerDomain.withRemaining], [TimerDomain.started]) — as ONE list edit. A
     * timer that cannot end there is left alone; none to move is no intent.
     */
    fun calendarTimerIntents(state: SchedulerState, added: List<Result>, atMillis: Long, nowMillis: Long): List<SchedulerIntent> {
        if (!timerCanEndAt(atMillis, nowMillis)) return emptyList()
        val ids = addedIds(added, Kind.Timer).toSet()
        if (ids.isEmpty()) return emptyList()
        val timers = state.timers.map { timer -> if (timer.id !in ids) timer else timerEndingAt(timer, atMillis, nowMillis) }
        return if (timers == state.timers) emptyList() else listOf(SchedulerIntent.SetTimers(timers))
    }

    /** [timer] put on the clock to end at [atMillis]: reset, its time left `atMillis − now`, started. */
    private fun timerEndingAt(timer: org.example.project.scheduler.model.TimerEntry, atMillis: Long, nowMillis: Long) =
        TimerDomain.started(TimerDomain.withRemaining(TimerDomain.reset(timer), atMillis - nowMillis, nowMillis), nowMillis)

    /**
     * PRD §8: **a ring DRAGGED on the calendar to [atMillis]** — the one list edit it is, or null where it changes
     * nothing.
     *
     * An alarm is a RULE (orange), and the drag is about ONE of its rings — the one at [fromMillis] — so the rule
     * is left where it is, less that date ([AlarmEntry.skippedEpochDays]), and the dragged ring becomes an ISOLATED
     * row of its own on that date at the new time of day ([AlarmEntry.onlyOnEpochDay], to the minute), which is
     * what the calendar outlines blue: the rule's rings on the other days do not move (user rule 2026-10-02). A
     * ring that is already isolated is simply given the new time. A timer is put on the clock to end there, as
     * "Add to the calendar" does ([calendarTimerIntents]); one that cannot end there (the past, or beyond its
     * longest run) is left alone. See [SchedulerDomain.ringOutline].
     */
    fun calendarRingMoveIntent(
        state: SchedulerState,
        id: String,
        timer: Boolean,
        /** The instant the dragged ring was at — which of the alarm's occurrences this is. */
        fromMillis: Long,
        atMillis: Long,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): SchedulerIntent? {
        if (timer) {
            if (!timerCanEndAt(atMillis, nowMillis)) return null
            val timers = state.timers.map {
                if (it.id != id) it else timerEndingAt(it, atMillis, nowMillis).copy(calendarPlaced = true)
            }
            return if (timers == state.timers) null else SchedulerIntent.SetTimers(timers)
        }
        val alarm = state.alarms.firstOrNull { it.id == id } ?: return null
        val local = Instant.fromEpochMilliseconds(atMillis).toLocalDateTime(timeZone)
        val minutes = local.hour * 60 + local.minute
        if (minutes == alarm.timeOfDayMinutes) return null
        if (alarm.isolated) {
            return SchedulerIntent.SetAlarms(state.alarms.map { if (it.id != id) it else it.copy(timeOfDayMinutes = minutes) })
        }
        val date = Instant.fromEpochMilliseconds(fromMillis).toLocalDateTime(timeZone).date
        val day = date.toEpochDays().toLong()
        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date.toEpochDays().toLong()
        val isolated = alarm.copy(
            id = AlarmDomain.mintAlarmId(state.alarms.map { it.id }),
            timeOfDayMinutes = minutes,
            days = setOf(date.dayOfWeek),
            onlyOnEpochDay = day,
            skippedEpochDays = emptySet(),
            isolatedFrom = alarm.id,
        )
        // The dates a year behind are dropped as new ones are added, so the row does not grow for ever.
        val rule = alarm.copy(
            skippedEpochDays = alarm.skippedEpochDays.filterTo(mutableSetOf()) { it >= today - SKIPPED_DAYS_KEPT } + day,
        )
        return SchedulerIntent.SetAlarms(state.alarms.flatMap { if (it.id != id) listOf(it) else listOf(rule, isolated) })
    }

    /** How far back an alarm keeps the dates a ring was dragged away from ([AlarmEntry.skippedEpochDays]). */
    private const val SKIPPED_DAYS_KEPT: Long = 366L

    /**
     * The "Add to the calendar" action: the element-window drafts of every added element that can be added at
     * [atMillis] ([calendarAddable]), seeded as that window seeds a fresh one ([CalendarElements.seeded]) — a task's
     * panel, a period of that kind, a tag of that reminder. Saved through the window's own path (`App`), so one Save
     * is what it always was.
     */
    fun calendarDrafts(
        state: SchedulerState,
        added: List<Result>,
        atMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        /**
         * Where a task's panel and a period end ([placementEnd]); null, or not after [atMillis] = each its own length.
         * A tag and a ring have no length of the calendar's to give.
         */
        endMillis: Long? = null,
        /** How many new tasks the tasks' "New task" row lays ([Placement.newTasks]). */
        newTasks: Int = 1,
    ): List<CalendarElements.Draft> {
        return added.filter { calendarAddable(state, it, atMillis, nowMillis = atMillis - 1) }.mapNotNull { row ->
            val pick = when {
                // User 2026-12-05: the tasks' "New task" row lays NEW tasks there — made at the Save, each named as a new
                // task is (the reducer names them, one after the other). It laid nothing before: "Add" stayed grey.
                row is ItemResult && row.kind == Kind.Creation && row.id == Kind.Task.name -> CalendarElements.Draft(
                    kind = CalendarElements.Kind.TaskPanel,
                    name = TaskNaming.newTaskName(state),
                    newTask = true,
                )
                row is TaskResult -> CalendarElements.Draft(
                    kind = CalendarElements.Kind.TaskPanel,
                    name = state.tasks[row.taskId]?.title.orEmpty(),
                    taskId = row.taskId,
                )
                row is ItemResult && row.kind == Kind.RestrictivePeriod -> CalendarElements.Draft(
                    kind = CalendarElements.Kind.RestrictivePeriod,
                    name = PeriodKinds.periodTitle(row.id),
                    periodKind = row.id,
                )
                row is ItemResult && row.kind == Kind.Reminder -> CalendarElements.Draft(
                    kind = CalendarElements.Kind.Reminder,
                    name = row.name,
                    reminderId = row.id,
                )
                // An alarm already there: it now rings at that time of day, that weekday among its days, switched on
                // — the element window's own edit of an alarm (`existingId`), so its other settings stay.
                row is ItemResult && row.kind == Kind.Alarm -> {
                    val alarm = state.alarms.firstOrNull { it.id == row.id } ?: return@mapNotNull null
                    val weekday = Instant.fromEpochMilliseconds(atMillis).toLocalDateTime(timeZone).dayOfWeek
                    return@mapNotNull CalendarElements.Draft(
                        kind = CalendarElements.Kind.Alarm,
                        existingId = alarm.id,
                        name = alarm.label,
                        startMillis = atMillis,
                        endMillis = atMillis + alarm.soundSeconds * 1000L,
                        // An alarm on one date only moves to the start's date ([CalendarElements.alarmEdited]): its
                        // weekdays are for when it repeats again, and are not this day's business.
                        alarmDays = if (alarm.onlyOnEpochDay != null) alarm.days else alarm.days + weekday,
                        alert = alarm.alert,
                        alarmArmed = true,
                    )
                }
                // The alarms' "creation" row: a NEW alarm there (anomaly 2026-10-07 — it was a "New alarm here" button
                // shown whatever was added, beside a lone task too). What is laid is what the list holds.
                row is ItemResult && row.kind == Kind.Creation && row.id == Kind.Alarm.name ->
                    return@mapNotNull calendarAlarmDraft(state, atMillis)
                else -> null
            } ?: return@mapNotNull null
            CalendarElements.seeded(
                pick,
                atMillis,
                panelSpanMillis = panelSpanMillis(state, pick.taskId),
                noScreenResilience = pick.taskId?.let { state.tasks[it]?.resilienceFor(PeriodKinds.NO_SCREEN) },
                newAlarm = state.newAlarmDefaults,
                periodSpanMillis = periodOwnLength(state, pick.periodKind),
            ).let { draft ->
                val spans = draft.kind == CalendarElements.Kind.TaskPanel || draft.kind == CalendarElements.Kind.RestrictivePeriod
                if (spans && endMillis != null && endMillis > atMillis) draft.copy(endMillis = endMillis) else draft
            }
        }.flatMap { draft -> if (draft.newTask) List(newTasks.coerceIn(1, MAX_NEW_TASKS)) { draft } else listOf(draft) }
    }

    /**
     * **Where "Add to the calendar" lays the added elements** (user rule 2026-10-05), said the way a quota's loop is:
     * a START — null until one is given, and the calendar filter's position stands for it then ([placementStart]) —
     * and an END stated as a LENGTH after the start ([endByDelta]) or as an instant of its own ([endMillis]; until one
     * is given, the length still says it). Local-only view state, kept with the Search window's configuration.
     *
     * The LENGTH is null until the user states one ([placementLength]): the added elements' own length stands for it
     * then ([placementDefaultLength]), else 1 hour (user rule 2026-10-05). Anomaly 2026-10-19 (*"the end field wasn't
     * already by default 15 minutes later. I had to click on the default button"*, and a 3-second ring's end 15 minutes
     * later): the length was a stored 1 hour the elements' own never replaced, and one stated for other elements stayed
     * on. So a stated length remembers the elements' own length it was stated over ([lengthOverMillis]) and gives way
     * once the added elements have another.
     */
    /**
     * User rule 2026-11-27 (*"For a context element, there should be a width and height values, right?"*): **the size a
     * window opens at** — [widthDp] × [heightDp], each side at most [maxWidthPercent] / [maxHeightPercent] of the room
     * the app gives it ([ContextDomain.fitted]). In dp and in shares of the room, never in pixels: it is synced, and the
     * same value must hold on a phone and on a desktop.
     */
    data class WindowSize(val widthDp: Int, val heightDp: Int, val maxWidthPercent: Int = 100, val maxHeightPercent: Int = 100) {
        /** As the user reads it: "520 × 560 dp", and the shares where one is not the whole room. */
        val text: String
            get() = "$widthDp × $heightDp dp" + if (maxWidthPercent == 100 && maxHeightPercent == 100) "" else ", at most $maxWidthPercent% × $maxHeightPercent% of the room"

        companion object {
            /** A side's least, as the frame's own ([org.example.project.ui.MIN_WINDOW_WIDTH_PX] is in px; this is dp). */
            const val MIN_DP: Int = 80
            const val MAX_DP: Int = 10_000

            /**
             * The stored sides read back, or null for none stored. A value an older or a hand-edited row holds out of range
             * is healed into it: a side between [MIN_DP] and [MAX_DP], a share between 1 and 100 (absent: 100).
             */
            fun of(width: Int?, height: Int?, maxWidth: Int?, maxHeight: Int?): WindowSize? {
                if (width == null || height == null) return null
                return WindowSize(
                    width.coerceIn(MIN_DP, MAX_DP), height.coerceIn(MIN_DP, MAX_DP),
                    (maxWidth ?: 100).coerceIn(1, 100), (maxHeight ?: 100).coerceIn(1, 100),
                )
            }
        }
    }

    data class Placement(
        val startMillis: Long? = null,
        val endByDelta: Boolean = true,
        val lengthMillis: Long? = null,
        val lengthOverMillis: Long? = null,
        val endMillis: Long? = null,
        /**
         * User 2026-12-05 (*"Add two tasks on the calendar on the position of the right-click"*): **how many new tasks
         * the "New task" row among the added elements lays**, side by side — each a pathless task named as every new
         * task is ([calendarDrafts]). Asked only while that row is added.
         */
        val newTasks: Int = 1,
    )

    /** The most new tasks one "Add to the calendar" lays from its "New task" row ([Placement.newTasks]). */
    const val MAX_NEW_TASKS: Int = 20

    /** What "Add to the calendar" ends after when neither the user nor the added elements say otherwise: 1 hour. */
    const val DEFAULT_PLACEMENT_LENGTH_MILLIS: Long = 3_600_000L

    /** The instant "Add to the calendar" lays at: the start given, else the calendar filter's position, else none. */
    fun placementStart(config: Config): Long? = config.placement.startMillis ?: config.filters.calendarAddAtMillis

    /**
     * The length "Add to the calendar"'s end is after the start ([Placement]): the one the user stated, unless the added
     * elements now have an own length ([ownLength], [placementDefaultLength]) other than the one it was stated over;
     * else their own; else 1 hour.
     */
    fun placementLength(placement: Placement, ownLength: Long?): Long =
        placement.lengthMillis?.takeIf { ownLength == null || ownLength == placement.lengthOverMillis }
            ?: ownLength
            ?: DEFAULT_PLACEMENT_LENGTH_MILLIS

    /** [placement] with [lengthMillis] stated by the user over the added elements' own length [ownLength]. */
    fun withPlacementLength(placement: Placement, lengthMillis: Long, ownLength: Long?): Placement =
        placement.copy(lengthMillis = lengthMillis, lengthOverMillis = ownLength)

    /** Where a block laid at [startMillis] ends as [placement] states it, the added elements' own length [ownLength]. */
    fun placementEnd(placement: Placement, startMillis: Long, ownLength: Long? = null): Long =
        placement.endMillis?.takeIf { !placement.endByDelta } ?: (startMillis + placementLength(placement, ownLength))

    /** Whether [placement] states an end that is not after [startMillis] — nothing is laid then. */
    fun placementRefused(placement: Placement, startMillis: Long, ownLength: Long? = null): Boolean =
        placementEnd(placement, startMillis, ownLength) <= startMillis

    /** An added element's own time of day ([elementTimesOfDay]): what the button is named and the second it sets. */
    data class ElementTime(val label: String, val secondOfDay: Int)

    /**
     * User rule 2026-10-18 (*"in 'Add to the calendar', there should be a button to set the time field to the one defined
     * in the 'Date and time'"*): **the times of day the added elements have of their own** — an alarm's time, a
     * reminder's time (one that has one), a timer's end, a calendar block's start — each a button beside the start's time
     * that sets it there and keeps the day chosen: an alarm put on another day at its own time rings there too
     * ([calendarDrafts]), a task laid at an alarm's time starts when it rings. Each named after its element; in the
     * order of the added list, one per element.
     */
    fun elementTimesOfDay(
        state: SchedulerState,
        added: List<Result>,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): List<ElementTime> {
        fun secondOf(millis: Long) = Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZone).let { it.hour * 3600 + it.minute * 60 + it.second }
        return added.filterIsInstance<ItemResult>().mapNotNull { row ->
            val name = row.name.ifBlank { row.kind.label }
            when (row.kind) {
                Kind.Alarm -> state.alarms.firstOrNull { it.id == row.id }?.let { ElementTime(name, it.timeOfDayMinutes * 60) }
                Kind.Reminder ->
                    state.chores.firstOrNull { it.id.ifEmpty { it.title } == row.id }
                        ?.takeIf { it.timeOfDayMinutes >= 0 }
                        ?.let { ElementTime(name, it.timeOfDayMinutes * 60) }
                Kind.Timer ->
                    state.timers.firstOrNull { it.id == row.id }
                        ?.let { ElementTime("$name (end)", secondOf(TimerDomain.endMomentMillis(it, nowMillis))) }
                Kind.CalendarBlock -> calendarBlockOf(state, row.id, timeZone)?.let { ElementTime("$name (start)", secondOf(it.startMillis)) }
                else -> null
            }
        }
    }

    /**
     * User rule 2026-10-11: *"If the added elements list is only a 15min screen break, then add a default button next
     * to the 'ends' field to set it to 15 minutes."* — widened 2026-10-14 (*"Under 'Add in the calendar' for a timer
     * element, the end field, there should be a button named 'default' to set the end of the block at 3 seconds after
     * the start if the sound is set to 3 seconds. […] Find as many elements as possible where it is relevant"*):
     * **the length the added elements have of their own** — the one every one of them has ([elementOwnLength]), or
     * null where one has none or two disagree. The button that sets it is called "Default" whatever gives it.
     */
    fun placementDefaultLength(state: SchedulerState, added: List<Result>): Long? {
        if (added.isEmpty()) return null
        val lengths = added.map { elementOwnLength(state, it) ?: return null }.distinct()
        return lengths.singleOrNull()
    }

    /**
     * The length ONE added element has of its own, or null where it has none:
     *  - a screen break: as long as its name implies (`docs/scheduler/scheduler requirements.md`: *"A screen break period lasts
     *    as long as its name implies"*) — the 5- and 15-minute ones; a 20-second one is shorter than the shortest
     *    block the calendar lays, so it has none;
     *  - a task: its minimum execution time, which is the length a panel of it is meant to reach;
     *  - the "sleep" period: the Sleep schedule's sleep time; "before bed": the length of its period before bed;
     *  - an alarm and a timer: how long its ring sounds ([org.example.project.scheduler.model.AlarmEntry.soundSeconds]).
     */
    fun elementOwnLength(state: SchedulerState, row: Result): Long? {
        if (row is TaskResult) return taskOwnLength(state, row.taskId)
        if (row !is ItemResult) return null
        val seconds = when (row.kind) {
            Kind.Alarm -> state.alarms.firstOrNull { it.id == row.id }?.soundSeconds
            Kind.Timer -> state.timers.firstOrNull { it.id == row.id }?.soundSeconds
            else -> null
        }
        if (seconds != null) return if (seconds > 0) seconds * 1_000L else null
        if (row.kind != Kind.RestrictivePeriod) return null
        return periodOwnLength(state, row.id)
    }

    /** A task's own length ([elementOwnLength]): its minimum execution time, or null where it has none. */
    fun taskOwnLength(state: SchedulerState, taskId: TaskId): Long? {
        val minutes = state.tasks[taskId]?.minimumMinutes ?: return null
        return if (minutes > 0) minutes * 60_000L else null
    }

    /**
     * What a NEW panel of [taskId] spans where nothing else says (PRD §8 Manual add): the task's own length, else 45
     * minutes — the calendar's element window and "Add to the calendar" alike.
     */
    fun panelSpanMillis(state: SchedulerState, taskId: TaskId?): Long =
        taskId?.let { taskOwnLength(state, it) } ?: DEFAULT_PANEL_SPAN_MILLIS

    /** A new panel of a task with no minimum time of its own spans this long ([panelSpanMillis]). */
    const val DEFAULT_PANEL_SPAN_MILLIS: Long = 45 * 60_000L

    /** A period kind's own length ([elementOwnLength]), or null where it has none. */
    fun periodOwnLength(state: SchedulerState, kind: String): Long? {
        breakLengthMillis(state, kind)?.let { length ->
            return if (length >= SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS) length else null
        }
        val minutes =
            when (kind) {
                // (No Sleep schedule on the account: no length to offer.)
                PeriodKinds.SLEEP -> state.sleep?.sleepDurationMinutes ?: return null
                PeriodKinds.BEFORE_BED -> state.sleep?.beforeBedMinutes ?: return null
                else -> return null
            }
        return if (minutes > 0) minutes * 60_000L else null
    }

    /** How long a screen break of [kind] lasts on this account, or null where [kind] is no screen break. */
    fun breakLengthMillis(state: SchedulerState, kind: String): Long? {
        val label = SchedulerDomain.breakLabelOfKind(kind) ?: return null
        return SchedulerDomain.dynamicPeriodSpecs(state.eyeBreaks.ifEmpty { SchedulerDomain.DEFAULT_SCREEN_BREAKS })
            .firstOrNull { it.label == label }?.durationMillis
    }

    /**
     * User rule 2026-10-11: *"If the user enters a value in the 'ends' field that implies that the added 15min break
     * violates the rules, meaning that it spans over more than 15 minutes and has a part in the future part of the
     * timeline, the user can't add it"* — the sentence saying why `[startMillis, endMillis)` cannot be laid for the
     * [added] elements, or null where it can: a screen break among them would last longer than its name implies while
     * reaching past [nowMillis]. Wholly behind the line it is the user rewriting history, which the requirements allow.
     */
    fun placementBreakViolation(state: SchedulerState, added: List<Result>, startMillis: Long, endMillis: Long, nowMillis: Long): String? {
        if (endMillis <= nowMillis) return null
        for (row in added) {
            if (row !is ItemResult || row.kind != Kind.RestrictivePeriod) continue
            val length = breakLengthMillis(state, row.id) ?: continue
            if (endMillis - startMillis > length) return "a " + row.name + " lasts " + lengthText(length) + ", and this one would reach past now."
        }
        return null
    }

    /** A length as a few words: "15 min", "8 h 30", "20 s". */
    fun lengthText(millis: Long): String {
        val seconds = millis / 1000
        return when {
            seconds < 60 -> "$seconds s"
            seconds % 3600 == 0L -> "${seconds / 3600} h"
            seconds < 3600 -> "${seconds / 60} min"
            else -> "${seconds / 3600} h ${(seconds % 3600 / 60).toString().padStart(2, '0')}"
        }
    }

    // ----- The calendar's blocks (user rule 2026-10-05) ----------------------------------------------------

    /**
     * **One blue outlined block of the calendar** — what a hand placed there, by the calendar's own reading of it:
     * a panel outlined [SchedulerDomain.PanelOutline.User] (a task's panel added, dragged or resized; a period drawn),
     * a reminder's tag ([SchedulerDomain.reminderTagOutline]) and a ring moved on the calendar
     * ([SchedulerDomain.ringOutline]: an isolated alarm, a timer put there). [owner] is the Search key ([keyOf]) of the
     * element it is a block of; a tag and a ring are an instant, their end their start.
     */
    data class CalendarBlock(
        val id: String,
        val owner: String,
        val name: String,
        val startMillis: Long,
        val endMillis: Long,
        /**
         * The kind of a period a RULE lays here — a night of the Sleep schedule, its period before bed — or null for
         * a block the state holds. One of a pattern that repeats for ever ([patternBlocks]).
         */
        val derivedKind: String? = null,
    )

    private const val BLOCK_ALARM_PREFIX: String = "alarm:"

    /** The id of the block ([CalendarBlock.id]) an isolated ring of the alarm [alarmId] is on the calendar. */
    fun alarmBlockId(alarmId: String): String = BLOCK_ALARM_PREFIX + alarmId
    private const val BLOCK_TIMER_PREFIX: String = "timer:"

    /** Every [CalendarBlock] of the account, in the timeline's order. */
    fun calendarBlocks(state: SchedulerState, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<CalendarBlock> {
        val out = ArrayList<CalendarBlock>()
        // As they stand on the calendar: a period an older build's line has crossed is listed over what is left of it.
        for (panel in SchedulerDomain.statedPanels(state)) {
            if (panel.chore) {
                val reminderId = SchedulerDomain.reminderIdOfChorePanel(panel.id) ?: continue
                out += CalendarBlock(panel.id, Kind.Reminder.name + "/" + reminderId, panel.title, panel.startEpochMillis, panel.startEpochMillis)
                continue
            }
            if (SchedulerDomain.panelOutline(panel) != SchedulerDomain.PanelOutline.User) continue
            if (panel.isRestrictivePeriod) {
                val kind = panel.restrictiveKind
                out += CalendarBlock(
                    panel.id, Kind.RestrictivePeriod.name + "/" + kind, PeriodKinds.periodTitle(kind),
                    panel.startEpochMillis, panel.endEpochMillis,
                )
            } else {
                val taskId = panel.taskId ?: continue
                out += CalendarBlock(
                    panel.id, taskKey(taskId), state.tasks[taskId]?.title?.ifBlank { null } ?: panel.title,
                    panel.startEpochMillis, panel.endEpochMillis,
                )
            }
        }
        for (alarm in state.alarms) {
            val day = alarm.onlyOnEpochDay ?: continue
            val at = AlarmDomain.occurrenceMillis(alarm, LocalDate.fromEpochDays(day.toInt()), timeZone)
            out += CalendarBlock(BLOCK_ALARM_PREFIX + alarm.id, Kind.Alarm.name + "/" + alarm.id, alarm.label.ifBlank { "Alarm" }, at, at)
        }
        for (timer in state.timers) {
            val at = timer.endsAtMillis?.takeIf { timer.calendarPlaced } ?: continue
            out += CalendarBlock(BLOCK_TIMER_PREFIX + timer.id, Kind.Timer.name + "/" + timer.id, timer.label.ifBlank { "Timer" }, at, at)
        }
        return out.sortedBy { it.startMillis }
    }

    /** The block a [Kind.CalendarBlock] row's id names, or null once it is gone from the calendar. */
    fun calendarBlockOf(state: SchedulerState, id: String, timeZone: TimeZone = TimeZone.currentSystemDefault()): CalendarBlock? =
        calendarBlocks(state, timeZone).firstOrNull { it.id == id }

    /**
     * User rule 2026-10-11: **every block the [added] elements have on the calendar**, in the timeline's order — what
     * the "Blocks on the calendar" action's drop-down lists ([blockOwners]).
     */
    fun blocksOfAdded(
        state: SchedulerState,
        added: List<Result>,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        /** The stretch whose PATTERN occurrences are listed too ([patternBlocks]); null: none. */
        patternsFrom: Long? = null,
        patternsUntil: Long? = null,
        /** The line and the engine's break record: the screen breaks drawn over that stretch ([breakBlocks]); null: none. */
        nowMillis: Long? = null,
        frozen: FrozenScreenBreaks? = null,
        /** What the calendar draws of the devices, per kind ([deviceBlocks]). */
        deviceBands: Map<String, List<TaskTimeRange>> = emptyMap(),
    ): List<CalendarBlock> {
        val owners = blockOwners(added).toSet()
        if (owners.isEmpty()) return emptyList()
        val placed = (calendarBlocks(state, timeZone).filter { it.owner in owners } + scriptBlocks(state, owners)).sortedBy { it.startMillis }
        if (patternsFrom == null || patternsUntil == null) return placed
        // (a break the user or a rule of theirs placed is that block: the machine enters it there)
        fun spot(block: CalendarBlock) = Triple(block.owner, block.startMillis, block.endMillis)
        val there = placed.mapTo(HashSet(), ::spot)
        return (placed + patternBlocks(state, owners, patternsFrom, patternsUntil, timeZone) + recordBlocks(state, owners, patternsFrom - RECORD_BLOCKS_BACK_MILLIS, patternsUntil) +
            (if (nowMillis == null) emptyList() else breakBlocks(state, owners, patternsFrom - RECORD_BLOCKS_BACK_MILLIS, patternsUntil, nowMillis, timeZone, frozen).filter { spot(it) !in there }) +
            deviceBlocks(owners, deviceBands))
            .distinctBy { it.id }.sortedBy { it.startMillis }
    }

    /**
     * **The blocks of [added] that [picked] names**, wherever they are: those the state holds and the script placed, and
     * the occurrences of a pattern (a night, its hour before bed, a later occurrence of a repeating block — listed in
     * "Blocks on the calendar" over a stretch from [fromMillis] that grows as its list is scrolled), looked for over
     * [PICKED_PATTERN_REACH_MILLIS] from it. What the "Checked blocks" actions act on.
     */
    fun pickedBlocks(
        state: SchedulerState, added: List<Result>, picked: Set<String>, fromMillis: Long, timeZone: TimeZone,
        nowMillis: Long? = null, frozen: FrozenScreenBreaks? = null, deviceBands: Map<String, List<TaskTimeRange>> = emptyMap(),
    ): List<CalendarBlock> {
        if (picked.isEmpty()) return emptyList()
        val placed = blocksOfAdded(state, added, timeZone).filter { it.id in picked }
        if (placed.size == picked.size) return placed
        val owners = blockOwners(added).toSet()
        val patterns =
            (patternBlocks(state, owners, fromMillis, fromMillis + PICKED_PATTERN_REACH_MILLIS, timeZone) + recordBlocks(state, owners, fromMillis - PICKED_PATTERN_REACH_MILLIS, fromMillis + PICKED_PATTERN_REACH_MILLIS) +
                (if (nowMillis == null) emptyList() else breakBlocks(state, owners, fromMillis - RECORD_BLOCKS_BACK_MILLIS, fromMillis + PATTERN_BREAK_REACH_MILLIS, nowMillis, timeZone, frozen)) +
                deviceBlocks(owners, deviceBands))
                .filter { it.id in picked }
        return (placed + patterns).distinctBy { it.id }.sortedBy { it.startMillis }
    }

    /**
     * `calendar requirements.md`: *"Any interval of element can be associated with a category"* — **the past runs of
     * [owners]' tasks** (each task's record) over `[fromMillis, untilMillis]`: an interval of the line the user can take
     * as theirs and label ([blockAdoptIntent]). Named by the task and the span ([recordOf]).
     */
    fun recordBlocks(state: SchedulerState, owners: Set<String>, fromMillis: Long, untilMillis: Long): List<CalendarBlock> =
        state.tasks.values.flatMap { task ->
            val owner = taskKey(task.id).takeIf { it in owners } ?: return@flatMap emptyList()
            task.record.filter { it.endEpochMillis > fromMillis && it.startEpochMillis < untilMillis && it.endEpochMillis > it.startEpochMillis }.map {
                CalendarBlock("$RECORD_BLOCK_PREFIX${task.id.value}/${it.startEpochMillis}/${it.endEpochMillis}", owner, task.title.ifBlank { "(untitled)" }, it.startEpochMillis, it.endEpochMillis)
            }
        }

    /**
     * `calendar requirements.md`: *"Any interval of element can be associated with a category"* — **the screen breaks of
     * [owners]' kinds** the calendar draws over `[fromMillis, untilMillis]`: those the line banked ([frozen]'s record) and
     * those its walk lays ahead of [nowMillis], read through the calls the calendar draws them with
     * ([SchedulerDomain.breakEnvironment], [SchedulerDomain.screenBreakPanels]). Taken as the user's where they stand
     * ([blockAdoptIntent]: a period of the break's kind the user placed, which the machine enters there). Named by the
     * kind and the span ([breakOf]). None without the engine's record ([frozen] null).
     */
    fun breakBlocks(
        state: SchedulerState, owners: Set<String>, fromMillis: Long, untilMillis: Long, nowMillis: Long, timeZone: TimeZone,
        frozen: org.example.project.scheduler.domain.FrozenScreenBreaks?,
    ): List<CalendarBlock> {
        if (frozen == null) return emptyList()
        fun periodKey(kind: String) = Kind.RestrictivePeriod.name + "/" + kind
        val kinds = PeriodKinds.BREAK_KINDS.filter { periodKey(it) in owners }.toSet()
        if (kinds.isEmpty() || untilMillis <= fromMillis) return emptyList()
        val spans = ArrayList<Triple<String, Long, Long>>()
        SchedulerDomain.takenScreenBreakPanels(
            state.eyeBreaks, fromMillis, minOf(untilMillis, nowMillis) - 1, frozen, panels = PanelRepeats.expand(state, fromMillis, untilMillis, timeZone),
        )
            .filter { it.periodKind in kinds }.forEach { spans += Triple(it.periodKind, it.startEpochMillis, it.endEpochMillis) }
        if (untilMillis > nowMillis) {
            // (whoever reads the list is at a device)
            val mode = SchedulerDomain.tpMode(state, anyDeviceUnlocked = true, nowMillis = nowMillis)
            val env =
                SchedulerDomain.breakEnvironment(
                    state, nowMillis, untilMillis, timeZone, mode = mode, frozen = frozen,
                    planned = state.script.windows?.let { SchedulerDomain.plannedWith(state, it.panels, nowMillis) },
                )
            SchedulerDomain.screenBreakPanels(state.eyeBreaks, nowMillis, untilMillis, env.periods, mode, env.frozen)
                .filter { it.periodKind in kinds && it.startEpochMillis >= nowMillis }
                .forEach { spans += Triple(it.periodKind, it.startEpochMillis, it.endEpochMillis) }
        }
        return spans.distinct().map { (kind, a, b) ->
            CalendarBlock("$BREAK_BLOCK_PREFIX$kind/$a/$b", periodKey(kind), PeriodKinds.periodTitle(kind), a, b)
        }
    }

    /**
     * `calendar requirements.md`: *"Any interval of elements on the calendar is an element"* — **where the devices had their screen on**,
     * of [owners]' kinds, as the calendar draws it ([bands], per kind of [PeriodKinds.DEVICE_KINDS]: worked out in the one place that knows
     * the days shown, [ScreenElements]). *""screen on" (but can be edited later by the user)"*: edited, one is the user's period there
     * ([blockAdoptIntent]); removed, a period "x -> no B" is ([blockRemoveIntents]). Named by the kind and the span ([deviceOf]).
     */
    fun deviceBlocks(owners: Set<String>, bands: Map<String, List<TaskTimeRange>>): List<CalendarBlock> =
        bands.flatMap { (kind, spans) ->
            val owner = Kind.RestrictivePeriod.name + "/" + kind
            if (owner !in owners) return@flatMap emptyList()
            spans.filter { it.endEpochMillis > it.startEpochMillis }.distinct().map {
                CalendarBlock("$DEVICE_BLOCK_PREFIX$kind/${it.startEpochMillis}/${it.endEpochMillis}", owner, PeriodKinds.periodTitle(kind), it.startEpochMillis, it.endEpochMillis)
            }
        }

    /** The kind and the span a [deviceBlocks] block names; null for any other block. */
    fun deviceOf(block: CalendarBlock): Triple<String, Long, Long>? = kindAndSpan(block, DEVICE_BLOCK_PREFIX)

    private const val DEVICE_BLOCK_PREFIX: String = "device-block/"

    /** The kind and the span a [breakBlocks] block names; null for any other block. */
    fun breakOf(block: CalendarBlock): Triple<String, Long, Long>? = kindAndSpan(block, BREAK_BLOCK_PREFIX)

    private fun kindAndSpan(block: CalendarBlock, prefix: String): Triple<String, Long, Long>? {
        if (!block.id.startsWith(prefix)) return null
        val rest = block.id.removePrefix(prefix)
        val end = rest.substringAfterLast("/").toLongOrNull() ?: return null
        val head = rest.substringBeforeLast("/")
        val start = head.substringAfterLast("/").toLongOrNull() ?: return null
        return Triple(head.substringBeforeLast("/"), start, end)
    }

    private const val BREAK_BLOCK_PREFIX: String = "break-block/"

    /** The task and the span a [recordBlocks] block names; null for any other block. */
    fun recordOf(block: CalendarBlock): Triple<TaskId, Long, Long>? {
        if (!block.id.startsWith(RECORD_BLOCK_PREFIX)) return null
        val rest = block.id.removePrefix(RECORD_BLOCK_PREFIX)
        val end = rest.substringAfterLast("/").toLongOrNull() ?: return null
        val head = rest.substringBeforeLast("/")
        val start = head.substringAfterLast("/").toLongOrNull() ?: return null
        return Triple(TaskId(head.substringBeforeLast("/")), start, end)
    }

    private const val RECORD_BLOCK_PREFIX: String = "record-block/"

    /** How far back the past runs are listed and looked for ([recordBlocks]): a week before the stretch asked. */
    const val RECORD_BLOCKS_BACK_MILLIS: Long = 7L * 86_400_000L

    /** How far ahead [pickedBlocks] looks for a checked occurrence of a pattern: a year and a day. */
    const val PICKED_PATTERN_REACH_MILLIS: Long = 366L * 86_400_000L

    /** How far ahead [pickedBlocks] walks the screen breaks for a checked one: a month and a day (the walk is not free). */
    const val PATTERN_BREAK_REACH_MILLIS: Long = 31L * 86_400_000L

    /**
     * `docs/scheduler/calendar requirements.md`: *"When a user edits an interval of an element, it becomes outlined in
     * blue"* — so an interval the generated script placed can be edited too, and **the blocks of [owners] the script
     * placed** are listed beside the user's: a task's runs ahead of the line (bounded by the plan's reach), and what the
     * user's rules require: the periods, and the tasks they put behind the chip. Edited (moved, given a category…) one is the
     * user's from then on ([SchedulerIntent.SetPanelsCategory], [blockEditIntent]).
     */
    fun scriptBlocks(state: SchedulerState, owners: Set<String>): List<CalendarBlock> =
        state.panels.mapNotNull { panel ->
            if (SchedulerDomain.isRuleLaid(panel) && panel.isRestrictivePeriod) {
                val owner = Kind.RestrictivePeriod.name + "/" + panel.restrictiveKind
                return@mapNotNull if (owner !in owners) null
                else CalendarBlock(panel.id, owner, PeriodKinds.periodTitle(panel.restrictiveKind), panel.startEpochMillis, panel.endEpochMillis)
            }
            if (!SchedulerDomain.isOfTheScript(panel) || panel.chore || panel.screenBreak || panel.sleep || panel.isRestrictivePeriod) return@mapNotNull null
            val taskId = panel.taskId ?: return@mapNotNull null
            val owner = taskKey(taskId).takeIf { it in owners } ?: return@mapNotNull null
            CalendarBlock(panel.id, owner, state.tasks[taskId]?.title?.ifBlank { null } ?: panel.title, panel.startEpochMillis, panel.endEpochMillis)
        }

    /**
     * Anomaly 2026-10-11 (*"In the Sleep period actions … I see only one block. Since it is a pattern that repeats
     * infinitely, they must not all showing in the drop-down list, but more must show as the user scrolls down"*):
     * **the occurrences a pattern lays over `[fromMillis, untilMillis)`** for the elements [owners] name — the nights
     * of the Sleep schedule and its periods before bed ([CalendarBlock.derivedKind]), and the occurrences of a panel the user
     * made repeat ([PanelRepeats]) as they stand on the calendar — less what newer blocks take of them, and but the first where
     * it stands whole: that one is the panel ([calendarBlocks]). A pattern has no end, so the caller asks for a stretch and for
     * more as its list is scrolled. An occurrence taken out of its pattern (dragged, edited, removed) is not one of these.
     */
    fun patternBlocks(state: SchedulerState, owners: Set<String>, fromMillis: Long, untilMillis: Long, timeZone: TimeZone): List<CalendarBlock> {
        val out = ArrayList<CalendarBlock>()
        fun periodKey(kind: String) = Kind.RestrictivePeriod.name + "/" + kind
        /** Those of [laid], of [kind], that are not wholly where the user removed them or put something they cannot be with. */
        fun standing(laid: List<TaskPanel>, kind: String): List<TaskPanel> {
            if (laid.isEmpty()) return laid
            val placed = SchedulerDomain.placedRefusing(state, kind, laid.minOf { it.startEpochMillis }, laid.maxOf { it.endEpochMillis }, timeZone)
            return if (placed.isEmpty()) laid else laid.filter { SchedulerDomain.subtractRegions(listOf(TaskTimeRange(it.startEpochMillis, it.endEpochMillis)), placed).isNotEmpty() }
        }
        if (periodKey(PeriodKinds.SLEEP) in owners) {
            standing(SchedulerDomain.sleepPanels(state.sleep, fromMillis, untilMillis, timeZone), PeriodKinds.SLEEP).forEach {
                out += CalendarBlock(it.id, periodKey(PeriodKinds.SLEEP), PeriodKinds.periodTitle(PeriodKinds.SLEEP), it.startEpochMillis, it.endEpochMillis, PeriodKinds.SLEEP)
            }
        }
        if (periodKey(PeriodKinds.BEFORE_BED) in owners) {
            standing(SchedulerDomain.beforeBedPanels(state, fromMillis, untilMillis, timeZone), PeriodKinds.BEFORE_BED).forEach {
                out += CalendarBlock(it.id, periodKey(PeriodKinds.BEFORE_BED), PeriodKinds.periodTitle(PeriodKinds.BEFORE_BED), it.startEpochMillis, it.endEpochMillis, PeriodKinds.BEFORE_BED)
            }
        }
        for (panel in PanelRepeats.expand(state, fromMillis, untilMillis, timeZone)) {
            if (!PanelRepeats.isOccurrence(panel) || !SchedulerDomain.isPinnedByUser(panel)) continue
            val owner = if (panel.isRestrictivePeriod) periodKey(panel.restrictiveKind) else panel.taskId?.let(::taskKey) ?: continue
            if (owner !in owners) continue
            val name = if (panel.isRestrictivePeriod) PeriodKinds.periodTitle(panel.restrictiveKind) else state.tasks[panel.taskId]?.title?.ifBlank { null } ?: panel.title
            out += CalendarBlock(panel.id, owner, name, panel.startEpochMillis, panel.endEpochMillis)
        }
        return out
    }

    /**
     * Anomaly 2026-10-11 (*"I still have the Sleep block starting today at 5:15, even though in the calendar it starts
     * at now line"*): **the span the calendar draws a rule-laid [block] over**, out of the [pieces] it draws of that
     * kind — the schedule gives a night (an hour before bed) its whole span, and the calendar cuts it where
     * the user placed a task (`SchedulerDomain.giveWayToPlacedTasks`). From the first piece
     * inside the rule's span to the last; a piece that reaches outside it is another period and is not read. Null for
     * a block a hand placed (its stored span is the drawn one) and where the calendar draws nothing of it — off the
     * days it shows, or wholly given up.
     */
    fun blockDrawnSpan(block: CalendarBlock, pieces: List<TaskTimeRange>): TaskTimeRange? {
        if (block.derivedKind == null) return null
        val own =
            pieces.filter { it.endEpochMillis > it.startEpochMillis && it.startEpochMillis >= block.startMillis && it.endEpochMillis <= block.endMillis }
        if (own.isEmpty()) return null
        return TaskTimeRange(own.minOf { it.startEpochMillis }, own.maxOf { it.endEpochMillis })
    }

    /**
     * Anomaly 2026-10-11 (*"The date/time of the start/end of a block doesn't update as it gets changed in the
     * calendar"*): **[picked] once the calendar has changed from [before] to [after]** — a checked block that is gone
     * while a block of the SAME element has appeared is that block under a new id (a night dragged out of the Sleep
     * schedule, an occurrence taken out of its pattern, several panels committed as one), so the new id is checked in
     * its place. Paired per element, in the timeline's order; a block that simply left (removed) leaves the picked
     * ones, and a block that simply arrived is not checked. The same set where nothing of the kind happened.
     */
    fun pickedBlocksFollowing(picked: Set<String>, before: List<CalendarBlock>, after: List<CalendarBlock>): Set<String> {
        if (picked.isEmpty() || before.isEmpty()) return picked
        val now = after.mapTo(HashSet()) { it.id }
        val was = before.associateBy { it.id }
        val gone = picked.mapNotNull { id -> was[id]?.takeIf { id !in now } }
        if (gone.isEmpty()) return picked
        // What appeared: a block the state holds (never one more occurrence of a pattern scrolled into the list).
        val fresh = after.filter { it.id !in was && !blockIsOfPattern(it) }.groupBy { it.owner }.mapValues { it.value.toMutableList() }
        var out = picked
        for (block in gone.sortedBy { it.startMillis }) {
            val next = fresh[block.owner]?.removeFirstOrNull() ?: continue
            out = out - block.id + next.id
        }
        return out
    }

    /** Whether [block] is one occurrence of a pattern: edited or dragged, it leaves the pattern and is a block of its own. */
    fun blockIsOfPattern(block: CalendarBlock): Boolean = block.derivedKind != null || PanelRepeats.baseIdOf(block.id) != null

    /**
     * The id [block] is listed under once [blockEditIntent] is applied: its own — except an occurrence of a pattern and
     * what the generated script placed, which become the panel the state mints next (the reducers allocate it first; the
     * pieces newer blocks cut an occurrence into, one after the other). What lets the list keep showing the block the user is
     * in the middle of editing.
     */
    fun blockIdAfterEdit(state: SchedulerState, block: CalendarBlock, timeZone: TimeZone = TimeZone.currentSystemDefault()): String {
        if (!blockIsOfPattern(block) && state.panels.none { it.id == block.id && SchedulerDomain.isOfTheScript(it) }) return block.id
        val base = PanelRepeats.baseOf(state, block.id)
        val occurrence = base?.let { PanelRepeats.occurrence(it, PanelRepeats.indexOf(block.id) ?: return@let null, timeZone) }
        val piece = occurrence?.let { PanelRepeats.piecesOf(state, it, timeZone) }?.indexOfFirst { it.id == block.id } ?: 0
        return "panel/" + SchedulerState.mintedNumber(state.nextPanelCounter + maxOf(piece, 0))
    }

    /** The alarm's or timer's id where [block] is a ring; null for a panel, a tag or a period. */
    fun blockRingId(block: CalendarBlock): String? =
        when {
            block.id.startsWith(BLOCK_ALARM_PREFIX) -> block.id.removePrefix(BLOCK_ALARM_PREFIX)
            block.id.startsWith(BLOCK_TIMER_PREFIX) -> block.id.removePrefix(BLOCK_TIMER_PREFIX)
            else -> null
        }

    /** A tag and a ring are an instant: one day-and-time, no end of their own. */
    fun blockIsInstant(block: CalendarBlock): Boolean = block.endMillis <= block.startMillis

    /** An isolated alarm's ring keeps its day: an alarm rings at a TIME OF DAY, and its date is the one it was moved on. */
    fun blockKeepsItsDay(block: CalendarBlock): Boolean = block.id.startsWith(BLOCK_ALARM_PREFIX)

    /**
     * **The edit that puts [block] over `[startMillis, endMillis)`** — the one a drag of it on the calendar commits:
     * a task's panel or a period through [SchedulerIntent.UpdateTaskPanel] (placed by hand, so the existence pin), a
     * reminder's tag through the calendar's own element save, a ring through [calendarRingMoveIntent]. Null where
     * there is nothing to write: the block is gone, the span is not one (an end before the start), or it is where
     * it already stands.
     */
    fun blockEditIntent(
        state: SchedulerState,
        block: CalendarBlock,
        startMillis: Long,
        endMillis: Long,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): SchedulerIntent? {
        if (block.id.startsWith(BLOCK_ALARM_PREFIX)) {
            return calendarRingMoveIntent(state, block.id.removePrefix(BLOCK_ALARM_PREFIX), false, block.startMillis, startMillis, nowMillis, timeZone)
        }
        if (block.id.startsWith(BLOCK_TIMER_PREFIX)) {
            return calendarRingMoveIntent(state, block.id.removePrefix(BLOCK_TIMER_PREFIX), true, block.startMillis, startMillis, nowMillis, timeZone)
        }
        recordOf(block)?.let { (taskId, start, end) ->
            // A past run of the task: the user's block at the span asked (as the calendar's drag of it makes it).
            val task = state.tasks[taskId] ?: return null
            if (task.record.none { it.startEpochMillis == start && it.endEpochMillis == end }) return null
            if (startMillis == start && endMillis == end) return null
            return SchedulerIntent.PinRecordAsPanel(taskId, start, end, taskId, task.title, startMillis, endMillis, SchedulerDomain.pinsAfterHandPlacement(PanelPins()))
        }
        if (block.derivedKind != null) {
            // A night of the schedule (or its period before bed): it leaves the schedule and is the user's period.
            if (endMillis <= startMillis || (startMillis == block.startMillis && endMillis == block.endMillis)) return null
            return SchedulerIntent.PlaceDerivedPeriod(block.derivedKind, block.startMillis, block.endMillis, startMillis, endMillis)
        }
        // An occurrence of a repeating panel is written through its own id: it leaves the pattern as an exception.
        val panel = PanelRepeats.panelOf(state, block.id, timeZone) ?: return null
        if (panel.chore) {
            if (startMillis == panel.startEpochMillis) return null
            return SchedulerIntent.AddCalendarElements(
                listOf(
                    CalendarElements.Draft(
                        kind = CalendarElements.Kind.Reminder,
                        existingId = panel.id,
                        name = panel.title,
                        startMillis = startMillis,
                        endMillis = startMillis,
                        reminderId = SchedulerDomain.reminderIdOfChorePanel(panel.id).orEmpty(),
                        reminderChecked = panel.checked,
                        // Put there by hand, as a drag of it pins it.
                        reminderPinned = true,
                    ),
                ),
            )
        }
        // (an end that is the start states a point)
        if (endMillis < startMillis) return null
        val end = if (SchedulerDomain.isPoint(startMillis, endMillis)) SchedulerDomain.placedEnd(startMillis, endMillis) else endMillis
        if (startMillis == block.startMillis && end == block.endMillis) return null
        return SchedulerIntent.UpdateTaskPanel(
            panel.id, panel.taskId, panel.title, startMillis, end, SchedulerDomain.pinsAfterHandPlacement(panel.pins),
        )
    }

    /**
     * User rule 2026-11-25: **the panel [block] is** — the one the state holds, or the occurrence of a repeating one under
     * its own id (written through it, it leaves its pattern), with how its pattern repeats — and null for a ring, a night of a
     * rule or a gone block.
     */
    fun blockPanel(state: SchedulerState, block: CalendarBlock, timeZone: TimeZone = TimeZone.currentSystemDefault()): TaskPanel? {
        if (block.derivedKind != null || blockRingId(block) != null) return null
        val panel = PanelRepeats.panelOf(state, block.id, timeZone) ?: return null
        return if (PanelRepeats.isOccurrence(panel)) panel.copy(repeat = PanelRepeats.baseOf(state, block.id)?.repeat) else panel
    }

    /**
     * `calendar requirements.md`: *"Any interval of element can be associated with a category"* — **what takes [block]
     * out of its rule where it stands**, when the state holds no panel of it: a night of the Sleep schedule or its hour
     * before bed is the user's period there ([SchedulerIntent.PlaceDerivedPeriod] over its own span, as a drag of it
     * dispatches, [blockEditIntent]). Null for anything else: a later occurrence of a repeating block is named by its own
     * id ([SchedulerIntent.SetPanelsCategory] takes it out of its pattern).
     */
    fun blockAdoptIntent(state: SchedulerState, block: CalendarBlock): SchedulerIntent? {
        if (state.panels.any { it.id == block.id }) return null
        deviceOf(block)?.let { (kind, start, end) ->
            // Where a device had its screen on: the user's period of that element over it.
            return SchedulerIntent.AddRestrictivePeriod(kind, start, end)
        }
        breakOf(block)?.let { (kind, start, end) ->
            // A screen break the line banked or its walk lays: a break of that kind the user placed there.
            return SchedulerIntent.AddRestrictivePeriod(kind, start, end)
        }
        recordOf(block)?.let { (taskId, start, end) ->
            // A past run of the task (its record): the user's block there, the same span (as a drag of it makes it).
            val task = state.tasks[taskId] ?: return null
            if (task.record.none { it.startEpochMillis == start && it.endEpochMillis == end }) return null
            return SchedulerIntent.PinRecordAsPanel(
                taskId, start, end, taskId, task.title, start, end, SchedulerDomain.pinsAfterHandPlacement(org.example.project.scheduler.model.PanelPins()),
            )
        }
        val kind = block.derivedKind ?: return null
        return SchedulerIntent.PlaceDerivedPeriod(kind, block.startMillis, block.endMillis, block.startMillis, block.endMillis)
    }

    /**
     * User rule 2026-11-25: **what writes a change of [block]'s panel** that is not where it stands — its task, its pins,
     * its repetition, an open bound — through [SchedulerIntent.UpdateTaskPanel], the block editor's Save; a reminder's
     * tag (done, pinned) through the calendar's element save, as a drag of it does. Null where nothing changes.
     */
    fun blockPanelIntent(
        state: SchedulerState,
        block: CalendarBlock,
        taskId: TaskId? = null,
        title: String? = null,
        pins: PanelPins? = null,
        repeatEveryDays: Int? = null,
        startMillis: Long? = null,
        endMillis: Long? = null,
        reminderChecked: Boolean? = null,
        reminderPinned: Boolean? = null,
    ): SchedulerIntent? {
        val panel = blockPanel(state, block) ?: return null
        if (panel.chore) {
            val checked = reminderChecked ?: panel.checked
            val pinned = reminderPinned ?: panel.pinned
            if (checked == panel.checked && pinned == panel.pinned) return null
            return SchedulerIntent.AddCalendarElements(
                listOf(
                    CalendarElements.Draft(
                        kind = CalendarElements.Kind.Reminder,
                        existingId = panel.id,
                        name = panel.title,
                        startMillis = panel.startEpochMillis,
                        endMillis = panel.startEpochMillis,
                        reminderId = SchedulerDomain.reminderIdOfChorePanel(panel.id).orEmpty(),
                        reminderChecked = checked,
                        reminderPinned = pinned,
                    ),
                ),
            )
        }
        val nextTask = taskId ?: panel.taskId
        val nextTitle = title ?: panel.title
        val askedPins = pins ?: SchedulerDomain.pinsOf(panel)
        // An edit of the block makes it the user's, pinned — unless it is its existence pin that is switched off.
        val nextPins = SchedulerDomain.pinsAfterEdit(SchedulerDomain.pinsOf(panel), askedPins)
        val start = startMillis ?: panel.startEpochMillis
        val end = endMillis ?: panel.endEpochMillis
        val repeatNow = panel.repeat?.everyDays ?: 0
        val unchanged =
            nextTask == panel.taskId && nextTitle == panel.title && askedPins == SchedulerDomain.pinsOf(panel) && start == panel.startEpochMillis &&
                end == panel.endEpochMillis && (repeatEveryDays == null || repeatEveryDays == repeatNow)
        if (unchanged || end <= start) return null
        return SchedulerIntent.UpdateTaskPanel(panel.id, nextTask, nextTitle, start, end, nextPins, repeatEveryDays = repeatEveryDays)
    }

    /**
     * **What takes [blocks] off the calendar**: `docs/scheduler/calendar requirements.md`: *"If the user wants to remove B at
     * [20, 70], under the hood it actually doesn't remove B but places a period x outlined in blue with 'x -> no B'"* — B a
     * panel, an occurrence of a repeating one, the work done, a night of the Sleep schedule or its period before bed, a screen
     * break, a stretch a device had its screen on ([SchedulerIntent.RemoveTaskPanels], one unit). An isolated ring's row is deleted (the rule it
     * left already skips that day, so nothing rings then); a timer put on the calendar is no longer a block of it (it goes on
     * running — stopping it is the timer's own action).
     */
    fun blockRemoveIntents(state: SchedulerState, blocks: List<CalendarBlock>): List<SchedulerIntent> {
        val ids = blocks.mapTo(HashSet()) { it.id }
        val out = ArrayList<SchedulerIntent>()
        val others =
            blocks.mapNotNull { block ->
                recordOf(block)?.let { (taskId, start, end) -> return@mapNotNull SchedulerIntent.LineInterval(taskId, "", start, end) }
                breakOf(block)?.let { (kind, start, end) -> return@mapNotNull SchedulerIntent.LineInterval(null, kind, start, end) }
                deviceOf(block)?.let { (kind, start, end) -> return@mapNotNull SchedulerIntent.LineInterval(null, kind, start, end) }
                block.derivedKind?.let { SchedulerIntent.LineInterval(null, it, block.startMillis, block.endMillis, origin = block.id) }
            }
        val derived = others.mapTo(HashSet()) { it.origin }
        val panels = state.panels.map { it.id }.filter { it in ids && it !in derived } + blocks.filter { it.derivedKind == null && PanelRepeats.baseIdOf(it.id) != null }.map { it.id }
        if (panels.isNotEmpty() || others.isNotEmpty()) out += SchedulerIntent.RemoveTaskPanels(panels.distinct(), others)
        val alarms = state.alarms.filterNot { (BLOCK_ALARM_PREFIX + it.id) in ids && it.isolated }
        if (alarms.size != state.alarms.size) out += SchedulerIntent.SetAlarms(alarms)
        val timers = state.timers.map { if ((BLOCK_TIMER_PREFIX + it.id) in ids && it.calendarPlaced) it.copy(calendarPlaced = false) else it }
        if (timers != state.timers) out += SchedulerIntent.SetTimers(timers)
        return out
    }

    /** The keys of the [added] elements that can have a block on the calendar ([CALENDAR_ADD_KINDS]), each once. */
    fun blockOwners(added: List<Result>): List<String> =
        added.filter { it.kind in CALENDAR_ADD_KINDS }.map(::keyOf).distinct()

    /**
     * **The blocks of the given elements** (user rule 2026-10-05): the Search window "Blocks on the calendar" opens —
     * the calendar blocks alone, those of [owners] ([Filters.blocksOf]), in the timeline's order.
     */
    fun blocksSearchConfig(owners: List<String>): Config =
        contextDefault(BLOCKS_CONTEXT).let { it.copy(filters = it.filters.copy(blocksOf = owners.toSet())) }

    /** A new alarm on the calendar: the element window's fresh alarm at [atMillis], the account's default configuration. */
    fun calendarAlarmDraft(state: SchedulerState, atMillis: Long): CalendarElements.Draft =
        CalendarElements.seeded(
            CalendarElements.Draft(kind = CalendarElements.Kind.Alarm),
            atMillis,
            panelSpanMillis = 0L,
            noScreenResilience = null,
            newAlarm = state.newAlarmDefaults,
        )

    /** The ids of every element of [kind] the account holds — what tells which ones a New or a Duplicate made. */
    fun elementIds(state: SchedulerState, kind: Kind): Set<String> =
        when (kind) {
            Kind.Task -> state.tasks.keys.mapTo(HashSet()) { it.value }
            Kind.Category -> state.categories.mapTo(HashSet()) { it.id.value }
            Kind.RestrictivePeriod -> state.allPeriodKinds.toSet()
            Kind.Alarm -> state.alarms.mapTo(HashSet()) { it.id }
            Kind.Timer -> state.timers.mapTo(HashSet()) { it.id }
            Kind.Chrono -> state.chronos.mapTo(HashSet()) { it.id }
            Kind.WorkplaceSetup -> state.workplaceSetups.mapTo(HashSet()) { it.id }
            Kind.Md -> state.mdElements.mapTo(HashSet()) { it.id }
            Kind.Audio -> state.audios.mapTo(HashSet()) { it.id }
            Kind.Playlist -> state.playlists.mapTo(HashSet()) { it.id }
            Kind.PresenceEvolution, Kind.MinimumEvolution -> PresenceEvolutions.shown(state, evolutionTargetOf(kind)).mapTo(HashSet()) { it.id }
            Kind.Quota -> state.quotas.mapTo(HashSet()) { it.id }
            Kind.Reminder -> state.chores.mapTo(HashSet()) { it.id }
            else -> emptySet()
        }

    /** The keys ([keyOf]) of the elements of [kind] [after] holds and [before] did not, in a stable order. */
    fun newElementKeys(before: SchedulerState, after: SchedulerState, kind: Kind): List<String> {
        val old = elementIds(before, kind)
        return (elementIds(after, kind) - old).sorted().map { kind.name + "/" + it }
    }

    /**
     * The added elements' **Duplicate** (user rule 2026-10-01): a copy of every added element of [kind], its title
     * with `" copy"` at the end. A task, a category and a period are copied by intents of their own
     * ([SchedulerIntent.DuplicateTasks] — one Undo/Redo unit for them all —, [SchedulerIntent.DuplicateCategory],
     * [SchedulerIntent.DuplicatePeriodKind]); an alarm, a timer, a chrono and a reminder are one more row of their
     * list, written through the list's own intent (a timer and a chrono idle — a copy is not a second run). Nothing
     * added of [kind] is no intent.
     */
    fun duplicateIntents(
        state: SchedulerState,
        added: List<Result>,
        kind: Kind,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): List<SchedulerIntent> {
        val rows = added.filterIsInstance<ItemResult>().filter { it.kind == kind }.distinctBy { it.id }
        fun named(id: String) = rows.first { it.id == id }.name + " copy"
        return when (kind) {
            Kind.Task -> addedTaskIds(state, added).takeIf { it.isNotEmpty() }?.let { listOf(SchedulerIntent.DuplicateTasks(it)) }.orEmpty()
            Kind.Category ->
                rows.map { CategoryId(it.id) }.filter { state.categoryById(it) != null }.map { SchedulerIntent.DuplicateCategory(it) }
            Kind.RestrictivePeriod -> addedPeriodKinds(state, added).map { SchedulerIntent.DuplicatePeriodKind(it) }
            Kind.Alarm -> {
                val ids = state.alarms.mapTo(HashSet()) { it.id }
                val copies = state.alarms.filter { a -> rows.any { it.id == a.id } }.map { alarm ->
                    alarm.copy(id = AlarmDomain.mintAlarmId(ids).also { ids += it }, label = named(alarm.id))
                }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetAlarms(state.alarms + copies))
            }
            Kind.Timer -> {
                val ids = state.timers.mapTo(HashSet()) { it.id }
                val copies = state.timers.filter { t -> rows.any { it.id == t.id } }.map { timer ->
                    timer.copy(
                        id = TimerDomain.mintTimerId(ids).also { ids += it },
                        label = named(timer.id),
                        endsAtMillis = null, remainingMillis = null, runMillis = null, endedAtMillis = null,
                    )
                }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetTimers(state.timers + copies))
            }
            Kind.Md -> {
                val ids = state.mdElements.mapTo(HashSet()) { it.id }
                val copies = state.mdElements.filter { m -> rows.any { it.id == m.id } }.map { it.copy(id = MdDomain.mintId(ids).also { id -> ids += id }) }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetMdElements(state.mdElements + copies))
            }
            Kind.Audio -> {
                val ids = state.audios.mapTo(HashSet()) { it.id }
                val copies = state.audios.filter { a -> rows.any { it.id == a.id } }.map { it.copy(id = AudioDomain.mintAudioId(ids).also { id -> ids += id }, title = named(it.id)) }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetAudios(state.audios + copies))
            }
            Kind.Playlist -> {
                val ids = state.playlists.mapTo(HashSet()) { it.id }
                val copies = state.playlists.filter { p -> rows.any { it.id == p.id } }.map { it.copy(id = AudioDomain.mintPlaylistId(ids).also { id -> ids += id }, title = named(it.id)) }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetPlaylists(state.playlists + copies))
            }
            Kind.WorkplaceSetup -> {
                val ids = state.workplaceSetups.mapTo(HashSet()) { it.id }
                val copies = state.workplaceSetups.filter { s -> rows.any { it.id == s.id } }.map { setup ->
                    setup.copy(id = WorkplaceDomain.mintId(ids).also { ids += it }, title = named(setup.id))
                }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetWorkplaceSetups(state.workplaceSetups + copies))
            }
            Kind.Chrono -> {
                val ids = state.chronos.mapTo(HashSet()) { it.id }
                val copies = state.chronos.filter { c -> rows.any { it.id == c.id } }.map { chrono ->
                    ChronoEntry(id = ChronoDomain.mintChronoId(ids).also { ids += it }, label = named(chrono.id))
                }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetChronos(state.chronos + copies))
            }
            Kind.Quota -> {
                val ids = state.quotas.mapTo(HashSet()) { it.id }
                val copies = state.quotas.filter { q -> rows.any { it.id == q.id } }.map { quota ->
                    quota.copy(id = QuotaDomain.mintQuotaId(ids).also { ids += it }, title = named(quota.id))
                }
                if (copies.isEmpty()) emptyList() else listOf(SchedulerIntent.SetQuotas(state.quotas + copies))
            }
            Kind.Reminder -> {
                // A blank id is minted by the reducer, as for a new reminder.
                val copies = state.chores.filter { c -> rows.any { it.id == c.id } }.map { it.copy(id = "", title = named(it.id)) }
                if (copies.isEmpty()) {
                    emptyList()
                } else {
                    val todayStart = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
                        .atStartOfDayIn(timeZone).toEpochMilliseconds()
                    listOf(SchedulerIntent.SetChores(state.chores + copies, todayStart, nowMillis))
                }
            }
            else -> emptyList()
        }
    }

    /**
     * The added elements' "remove the others" (user rule 2026-10-02): [added] left holding the selected [keys]
     * alone, in their order — unchanged when it holds none of them, so a stale press removes nothing.
     */
    fun keepingOnly(added: List<String>, keys: Collection<String>): List<String> =
        added.filter { it in keys }.ifEmpty { added }

    /** The added elements' "remove": the selected [keys] off the list, the others kept in their order. */
    fun removing(added: List<String>, keys: Collection<String>): List<String> = added.filterNot { it in keys }

    /** The ids of [kind]'s elements among [added], each once, in the list's order. */
    fun addedIds(added: List<Result>, kind: Kind): List<String> =
        added.filterIsInstance<ItemResult>().filter { it.kind == kind }.map { it.id }.distinct()

    /** The live tasks among [added], each once, in the list's order. */
    fun addedTaskIds(state: SchedulerState, added: List<Result>): List<TaskId> =
        added.filterIsInstance<TaskResult>().map { it.taskId }.filter { it in state.tasks }.distinct()

    /**
     * The added tasks the task edit window's leaf-only sections act on (resilience, schedule unit): the schedulable
     * leaves — a parent task is a grouping the scheduler never places, so a value on one is a number nothing reads.
     */
    fun addedLeafIds(state: SchedulerState, added: List<Result>): List<TaskId> =
        addedTaskIds(state, added).filter { SchedulerDomain.isLeafTask(state, it) }

    /** The cell each added task is acted on through, for the cell menu's entries: its first live occurrence. */
    fun addedTaskCells(state: SchedulerState, added: List<Result>): List<CellId> =
        addedTaskIds(state, added).mapNotNull { SchedulerDomain.firstTaskOccurrence(state, it)?.cellId }

    /** The kinds the resilience action's period field offers: those a task may be given a value for. */
    fun resilienceKinds(state: SchedulerState): List<String> =
        state.allPeriodKinds.filter { PeriodKinds.isResilienceEditable(it) && !PeriodKinds.saysNothingOfTasks(it) }

    /** The resilience action's period, as [Config.resiliencePeriod] names it, else the first kind it offers. */
    fun resiliencePeriodOf(state: SchedulerState, config: Config): String? {
        val kinds = resilienceKinds(state)
        return config.resiliencePeriod?.takeIf { it in kinds } ?: kinds.firstOrNull()
    }

    /**
     * The added DEFAULT periods a Reset would change — those whose drawing, combination rules or goals are not as the app
     * ships them, by their id (`ItemResult.id`, the kind's fixed name). Empty greys the button; a period of the
     * account's own has no default and is never one of them.
     */
    fun modifiedDefaultPeriods(state: SchedulerState, added: List<Result>): List<String> =
        added.filterIsInstance<ItemResult>()
            .filter { it.kind == Kind.RestrictivePeriod && it.id in state.allPeriodKinds && !PeriodKinds.isUserDefined(it.id) }
            .map { it.id }
            .distinct()
            .filter { kind ->
                kind in state.periodKindStyles ||
                    kind in PeriodKinds.BREAK_KINDS && (state.eyeGoals != null || state.blinkGoal != org.example.project.scheduler.model.BlinkGoal()) ||
                    PeriodKinds.combinationsReset(state.periodCombinations, setOf(kind)) !== state.periodCombinations
            }

    /**
     * The tasks a category is given to or taken off: [taskIds], and with [underToo] every task under each of them — the
     * live tree's sub-tree ([SchedulerDomain.structuralSubtreeTaskIds]), each task once, in order.
     */
    fun categoryTargets(state: SchedulerState, taskIds: List<TaskId>, underToo: Boolean): List<TaskId> =
        if (!underToo) taskIds
        else taskIds.flatMapTo(LinkedHashSet()) { listOf(it) + SchedulerDomain.structuralSubtreeTaskIds(state, it) }.toList()

    /**
     * [command] applied to the [added] rows of its kind, as the intents the app already has for it — never a
     * second write path. A tree edit over several tasks is ONE intent and so one Undo/Redo unit
     * ([SchedulerIntent.SetTasksCategory], [SchedulerIntent.SetTasksMinimumTime]); the alarms' switch rides
     * [SchedulerIntent.SetAlarms] like the row's own switch does. A timer's or a chrono's run is its own row's
     * button per element — a unit each since 2026-10-01 ([SchedulerIntent.StartTimer]). Nothing to change is no intent
     * at all.
     */
    fun addedIntents(
        state: SchedulerState,
        added: List<Result>,
        command: AddedCommand,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): List<SchedulerIntent> {
        fun idsOf(kind: Kind) = added.filterIsInstance<ItemResult>().filter { it.kind == kind }.mapTo(HashSet()) { it.id }
        val taskIds = added.filterIsInstance<TaskResult>().map { it.taskId }.filter { it in state.tasks }
        return when (command) {
            is AddedCommand.Delete -> {
                val ids = idsOf(command.kind)
                when (command.kind) {
                    Kind.Alarm -> {
                        val next = state.alarms.filterNot { it.id in ids }
                        if (next.size == state.alarms.size) emptyList() else listOf(SchedulerIntent.SetAlarms(next))
                    }
                    Kind.Timer -> {
                        val next = state.timers.filterNot { it.id in ids }
                        if (next.size == state.timers.size) emptyList() else listOf(SchedulerIntent.SetTimers(next))
                    }
                    Kind.Md -> {
                        val next = state.mdElements.filterNot { it.id in ids }
                        if (next.size == state.mdElements.size) emptyList() else listOf(SchedulerIntent.SetMdElements(next))
                    }
                    // A playlist keeps the id of an audio deleted: Ctrl+Z puts the audio back in its place there.
                    Kind.Audio -> {
                        val next = state.audios.filterNot { it.id in ids }
                        if (next.size == state.audios.size) emptyList() else listOf(SchedulerIntent.SetAudios(next))
                    }
                    Kind.Playlist -> {
                        val next = state.playlists.filterNot { it.id in ids }
                        if (next.size == state.playlists.size) emptyList() else listOf(SchedulerIntent.SetPlaylists(next))
                    }
                    // User rule 2026-11-20: a default evolution deleted is marked gone ([PresenceEvolutions.deleted]).
                    Kind.PresenceEvolution, Kind.MinimumEvolution -> {
                        val next = PresenceEvolutions.deleted(state, ids)
                        if (next == state.presenceEvolutions) emptyList() else listOf(SchedulerIntent.SetPresenceEvolutions(next))
                    }
                    Kind.WorkplaceSetup -> {
                        val next = state.workplaceSetups.filterNot { it.id in ids }
                        if (next.size == state.workplaceSetups.size) emptyList() else listOf(SchedulerIntent.SetWorkplaceSetups(next))
                    }
                    Kind.Chrono -> {
                        val next = state.chronos.filterNot { it.id in ids }
                        if (next.size == state.chronos.size) emptyList() else listOf(SchedulerIntent.SetChronos(next))
                    }
                    Kind.Quota -> {
                        val next = state.quotas.filterNot { it.id in ids }
                        if (next.size == state.quotas.size) emptyList() else listOf(SchedulerIntent.SetQuotas(next))
                    }
                    Kind.Reminder -> remindersIntent(state, state.chores.filterNot { it.id.ifEmpty { it.title } in ids }, nowMillis, timeZone)
                    Kind.Category ->
                        state.categories.filter { it.id.value in ids }.map { SchedulerIntent.DeleteCategory(it.id) }
                    // User rule 2026-12-01: wiped out of the account, ONE unit for them all.
                    Kind.Task -> taskIds.takeIf { it.isNotEmpty() }?.let { listOf(SchedulerIntent.WipeTasks(it)) }.orEmpty()
                    else -> emptyList()
                }
            }
            is AddedCommand.OnState -> command.intents(state)
            is AddedCommand.TimersEdit -> {
                val ids = idsOf(Kind.Timer)
                val next = state.timers.map { if (it.id in ids) command.change(it) else it }
                // The default configuration is its own setting, not a row of the list ([addedTimersOrDefault]).
                val default =
                    if (!defaultConfigurationAdded(added, Kind.Timer)) null
                    else command.change(state.newTimerDefaults.copy(id = DEFAULT_CONFIGURATION_ID)).let(NewElementDefaults::timerDefaults)
                        .takeIf { it != state.newTimerDefaults }
                listOfNotNull(
                    default?.let { SchedulerIntent.SetNewTimerDefaults(it) },
                    SchedulerIntent.SetTimers(next, command.editKey).takeIf { next != state.timers },
                )
            }
            is AddedCommand.RemindersEdit -> {
                val ids = idsOf(Kind.Reminder)
                // The default configuration is its own setting, not a row of the list ([addedRemindersOrDefault]).
                val default =
                    if (!defaultConfigurationAdded(added, Kind.Reminder)) null
                    else command.change(state.newReminderDefaults.copy(id = DEFAULT_CONFIGURATION_ID)).let(NewElementDefaults::reminderDefaults)
                        .takeIf { it != state.newReminderDefaults }
                listOfNotNull(default?.let { SchedulerIntent.SetNewReminderDefaults(it) }) +
                    remindersIntent(state, state.chores.map { if (it.id.ifEmpty { it.title } in ids) command.change(it) else it }, nowMillis, timeZone)
            }
            is AddedCommand.AlarmsEdit -> {
                val ids = idsOf(Kind.Alarm)
                val next = state.alarms.map { if (it.id in ids) command.change(it) else it }
                // The default configuration is its own setting, not a row of the list ([addedAlarmsOrDefault]).
                val default =
                    if (!defaultConfigurationAdded(added, Kind.Alarm)) null
                    else command.change(state.newAlarmDefaults.copy(id = DEFAULT_CONFIGURATION_ID)).let(NewElementDefaults::alarmDefaults)
                        .takeIf { it != state.newAlarmDefaults }
                listOfNotNull(
                    default?.let { SchedulerIntent.SetNewAlarmDefaults(it) },
                    SchedulerIntent.SetAlarms(next, command.editKey).takeIf { next != state.alarms },
                )
            }
            is AddedCommand.Titles -> {
                val titles = command.titles
                when (command.kind) {
                    Kind.Alarm -> {
                        val next = state.alarms.map { a -> titles[a.id]?.let { a.copy(label = it) } ?: a }
                        if (next == state.alarms) emptyList() else listOf(SchedulerIntent.SetAlarms(next, command.editKey))
                    }
                    Kind.Timer -> {
                        val next = state.timers.map { t -> titles[t.id]?.let { t.copy(label = it) } ?: t }
                        if (next == state.timers) emptyList() else listOf(SchedulerIntent.SetTimers(next, command.editKey))
                    }
                    Kind.Audio -> {
                        val next = state.audios.map { a -> titles[a.id]?.let { a.copy(title = it) } ?: a }
                        if (next == state.audios) emptyList() else listOf(SchedulerIntent.SetAudios(next, command.editKey))
                    }
                    Kind.Playlist -> {
                        val next = state.playlists.map { p -> titles[p.id]?.let { p.copy(title = it) } ?: p }
                        if (next == state.playlists) emptyList() else listOf(SchedulerIntent.SetPlaylists(next, command.editKey))
                    }
                    Kind.WorkplaceSetup -> {
                        val next = state.workplaceSetups.map { s -> titles[s.id]?.let { s.copy(title = it) } ?: s }
                        if (next == state.workplaceSetups) emptyList() else listOf(SchedulerIntent.SetWorkplaceSetups(next, command.editKey))
                    }
                    Kind.Chrono -> {
                        val next = state.chronos.map { c -> titles[c.id]?.let { c.copy(label = it) } ?: c }
                        if (next == state.chronos) emptyList() else listOf(SchedulerIntent.SetChronos(next, command.editKey))
                    }
                    Kind.Quota -> {
                        val next = state.quotas.map { q -> titles[q.id]?.let { q.copy(title = it) } ?: q }
                        // The default configuration's title is its own setting, not a row of the list.
                        val default = titles[DEFAULT_CONFIGURATION_ID]?.takeIf { it != state.newQuotaDefaults.title }
                        listOfNotNull(
                            default?.let { SchedulerIntent.SetNewQuotaDefaults(state.newQuotaDefaults.copy(title = it)) },
                            SchedulerIntent.SetQuotas(next, command.editKey).takeIf { next != state.quotas },
                        )
                    }
                    Kind.Reminder -> {
                        val next = state.chores.map { c -> titles[c.id.ifEmpty { c.title }]?.let { c.copy(title = it) } ?: c }
                        if (next == state.chores) {
                            emptyList()
                        } else {
                            val todayStart = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
                                .atStartOfDayIn(timeZone).toEpochMilliseconds()
                            listOf(SchedulerIntent.SetChores(next, todayStart, nowMillis))
                        }
                    }
                    else -> emptyList()
                }
            }
            AddedCommand.AlarmsTimeNow -> {
                val ids = idsOf(Kind.Alarm)
                val local = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone)
                val minutes = local.hour * 60 + local.minute
                val alarms = state.alarms.map { if (it.id in ids) it.copy(timeOfDayMinutes = minutes) else it }
                if (alarms == state.alarms) emptyList() else listOf(SchedulerIntent.SetAlarms(alarms))
            }
            AddedCommand.RemindersTimeNow -> {
                val ids = idsOf(Kind.Reminder)
                val local = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone)
                val minutes = local.hour * 60 + local.minute
                val chores = state.chores.map { if (it.id in ids) it.copy(timeOfDayMinutes = minutes) else it }
                if (chores == state.chores) {
                    emptyList()
                } else {
                    val todayStart = local.date.atStartOfDayIn(timeZone).toEpochMilliseconds()
                    listOf(SchedulerIntent.SetChores(chores, todayStart, nowMillis))
                }
            }
            is AddedCommand.Category ->
                if (taskIds.isEmpty()) emptyList()
                else listOf(SchedulerIntent.SetTasksCategory(categoryTargets(state, taskIds, command.underToo), command.categoryId, command.carried))
            is AddedCommand.NewTaskCategory -> {
                val title = command.title.trim()
                val existing = state.categories.firstOrNull { it.title.equals(title, ignoreCase = true) }
                val targets = categoryTargets(state, taskIds, command.underToo)
                when {
                    title.isEmpty() || taskIds.isEmpty() -> emptyList()
                    // A task cell category is never a task's (`applyAttachTaskCategory` refuses it): its name is taken.
                    existing != null && existing.kind != org.example.project.scheduler.model.CategoryKind.TaskId -> emptyList()
                    existing != null -> listOf(SchedulerIntent.SetTasksCategory(targets, existing.id, carried = true))
                    // The id the reducer will mint ([SchedulerState.allocateCategoryId]).
                    else -> listOf(
                        SchedulerIntent.CreateCategory(title),
                        SchedulerIntent.SetTasksCategory(targets, state.allocateCategoryId().first, carried = true),
                    )
                }
            }
            is AddedCommand.ElementParent -> ElementTree.parentIntents(state, added.map(::keyOf), command.parent, command.on)
            is AddedCommand.NewCategory -> {
                val title = command.title.trim()
                val existing = state.categories.firstOrNull { it.title.equals(title, ignoreCase = true) }
                when {
                    title.isEmpty() -> emptyList()
                    existing != null -> ElementTree.parentIntents(state, added.map(::keyOf), ElementTree.categoryKey(existing.id), on = true)
                    else -> {
                        // The id the reducer will mint ([SchedulerState.allocateCategoryId]): the links are asked of the state holding it.
                        val (id, allocated) = state.allocateCategoryId()
                        val made = allocated.copy(categories = allocated.categories + org.example.project.scheduler.model.Category(id = id, title = title))
                        listOf(SchedulerIntent.CreateCategory(title)) + ElementTree.parentIntents(made, added.map(::keyOf), ElementTree.categoryKey(id), on = true)
                    }
                }
            }
            is AddedCommand.NewParentTask -> {
                // The id the reducer will mint ([SchedulerState.allocateTaskId]): the links are asked of the state holding it.
                val title = command.title.trim().ifEmpty { TaskNaming.newTaskName(state) }
                val (id, allocated) = state.allocateTaskId()
                val made = allocated.copy(
                    tasks = allocated.tasks + (id to org.example.project.scheduler.model.Task(id = id, title = title, categoryIds = TaskNaming.newTaskCategories(state))),
                )
                listOf(SchedulerIntent.CreatePathlessTask(title)) + ElementTree.parentIntents(made, added.map(::keyOf), taskKey(id), on = true)
            }
            is AddedCommand.MinimumTime ->
                if (taskIds.isEmpty()) emptyList() else listOf(SchedulerIntent.SetTasksMinimumTime(taskIds, command.minutes))
            is AddedCommand.AlarmsOn -> {
                val ids = idsOf(Kind.Alarm)
                // User 2026-12-16: the default configuration's too, where the "New alarm" row is added ([addedAlarmsOrDefault]).
                val default = state.newAlarmDefaults.takeIf { defaultConfigurationAdded(added, Kind.Alarm) && it.enabled != command.on }
                listOfNotNull(default?.let { SchedulerIntent.SetNewAlarmDefaults(it.copy(enabled = command.on)) }) +
                    if (state.alarms.none { it.id in ids && it.enabled != command.on }) emptyList()
                    else listOf(SchedulerIntent.SetAlarms(state.alarms.map { if (it.id in ids) it.copy(enabled = command.on) else it }))
            }
            is AddedCommand.TimersRun -> {
                val ids = idsOf(Kind.Timer)
                state.timers.filter { it.id in ids }.mapNotNull { timer ->
                    when (command.step) {
                        RunStep.Start -> SchedulerIntent.StartTimer(timer.id, nowMillis).takeIf { !timer.running }
                        RunStep.Pause -> SchedulerIntent.PauseTimer(timer.id, nowMillis).takeIf { timer.running }
                        RunStep.Reset -> SchedulerIntent.ResetTimer(timer.id).takeIf { !timer.idle }
                    }
                }
            }
            is AddedCommand.Resilience -> {
                val ids = addedLeafIds(state, added)
                if (ids.isEmpty()) emptyList() else listOf(SchedulerIntent.SetPeriodResilience(ids, command.kind, command.value))
            }
            is AddedCommand.ScheduleUnit -> {
                val ids = addedLeafIds(state, added)
                if (ids.isEmpty()) emptyList() else listOf(SchedulerIntent.SetTasksScheduleUnit(ids, command.entries))
            }
            is AddedCommand.MdAdd -> {
                val keys = added.filter { ElementTree.isElement(it.kind) || ElementDefaults.levelOfKey(keyOf(it)) != null }.map(::keyOf)
                if (keys.isEmpty()) emptyList()
                else listOf(SchedulerIntent.SetMdElements(MdDomain.added(state.mdElements, MdDomain.mintId(state.mdElements.map { it.id }), keys, command.text)))
            }
            is AddedCommand.MdSetText -> {
                val next = state.mdElements.map { if (it.id == command.id) it.copy(text = command.text) else it }
                if (next == state.mdElements) emptyList() else listOf(SchedulerIntent.SetMdElements(next, command.editKey))
            }
            is AddedCommand.MdDissociate -> listOf(SchedulerIntent.Dissociate(MdDomain.keyOf(command.id), added.map(::keyOf)))
            is AddedCommand.WeightFormula -> listOf(SchedulerIntent.SetCellWeightFormula(command.cellId, command.formula))
            is AddedCommand.MinimumFormula ->
                if (taskIds.isEmpty()) emptyList() else listOf(SchedulerIntent.SetTasksMinimumFormula(taskIds.distinct(), command.formula))
            is AddedCommand.TreeName -> {
                val roots = treeRootsOf(added)
                if (roots.isEmpty()) emptyList() else listOf(SchedulerIntent.SetTreeName(roots, command.name))
            }
            is AddedCommand.AddUnder ->
                if (taskIds.isEmpty()) emptyList() else listOf(SchedulerIntent.AddTasksPath(taskIds.distinct(), command.parentTaskId))
            // The cell menu's own intents, per cell: collapsing is view state, and adding the template takes a list.
            AddedCommand.CollapseSubtrees -> addedTaskCells(state, added).map { SchedulerIntent.CollapseSubtrees(it) }
            AddedCommand.AddDefaultSubtree ->
                addedTaskCells(state, added).takeIf { it.isNotEmpty() && !state.defaultSubtreeIsEmpty }
                    ?.let { listOf(SchedulerIntent.AddDefaultSubtree(it)) }
                    .orEmpty()
            is AddedCommand.RemovePath -> listOf(SchedulerIntent.RemoveTaskPath(command.cellId))
            is AddedCommand.Raw -> listOf(command.intent)
            is AddedCommand.Drawing ->
                addedPeriodKinds(state, added)
                    .filter { state.periodKindConfig.drawing(it) != command.drawing }
                    .map { SchedulerIntent.SetPeriodDrawing(it, command.drawing) }
            AddedCommand.DeletePeriods ->
                addedPeriodKinds(state, added).filter(PeriodKinds::isUserDefined).map { SchedulerIntent.RemovePeriodKind(it) }
            AddedCommand.ResetDefaultPeriods ->
                modifiedDefaultPeriods(state, added).takeIf { it.isNotEmpty() }
                    ?.let { listOf(SchedulerIntent.ResetPeriodKinds(it)) }
                    .orEmpty()
            is AddedCommand.ChronosRun -> {
                val ids = idsOf(Kind.Chrono)
                state.chronos.filter { it.id in ids }.mapNotNull { chrono ->
                    when (command.step) {
                        RunStep.Start -> SchedulerIntent.StartChrono(chrono.id, nowMillis).takeIf { !chrono.running }
                        RunStep.Pause -> SchedulerIntent.PauseChrono(chrono.id, nowMillis).takeIf { chrono.running }
                        RunStep.Reset -> SchedulerIntent.ResetChrono(chrono.id).takeIf { !chrono.idle }
                    }
                }
            }
        }
    }

    // ----- Memo -----------------------------------------------------------------------------------

    /** What [shortestPathsInAnyTree] reads: the maps by IDENTITY (comparing them would cost the walk), the ids by value. */
    private class ShapeKey(state: SchedulerState) {
        private val cells = state.cells
        private val lists = state.lists
        private val tasks = state.tasks
        private val rootListId = state.rootListId

        fun sameAs(other: ShapeKey): Boolean =
            cells === other.cells && lists === other.lists && tasks === other.tasks && rootListId == other.rootListId
    }

    /**
     * A handful of results keyed by [ShapeKey]. The state is reduced on more than one thread, so the table is
     * an immutable value swapped whole: a race only costs a recomputation.
     */
    private class ShapeMemo<V>(private val capacity: Int) {
        @Volatile
        private var entries: List<Pair<ShapeKey, V>> = emptyList()

        fun lookup(key: ShapeKey): V? = entries.firstOrNull { (k, _) -> k.sameAs(key) }?.second

        fun store(key: ShapeKey, value: V) {
            entries = (listOf(key to value) + entries).take(capacity)
        }
    }

    private val shortestMemo = ShapeMemo<Map<TaskId, List<String>>>(capacity = 4)
}
